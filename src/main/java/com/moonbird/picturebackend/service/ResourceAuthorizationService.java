package com.moonbird.picturebackend.service;

import com.moonbird.picturebackend.exception.*;
import com.moonbird.picturebackend.mapper.*;
import com.moonbird.picturebackend.model.entity.*;
import com.moonbird.picturebackend.config.ContentSafetyProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ResourceAuthorizationService {
    private final PictureMapper pictures;
    private final SpaceMapper spaces;
    private final JdbcTemplate jdbc;
    private final ContentSafetyProperties contentSafety;

    public String spaceRole(Long spaceId, User actor) {
        if (spaceId == null || actor == null) return null;
        Space space = spaces.selectById(spaceId);
        if (space == null || space.getDeletedAt() != null) return null;
        if (actor.getId().equals(space.getOwnerUserId())) return "ADMIN";
        var rows = jdbc.queryForList("SELECT space_role FROM core.space_user WHERE space_id=? AND user_id=?", spaceId, actor.getId());
        return rows.isEmpty() ? null : rows.getFirst().get("space_role").toString().toUpperCase(Locale.ROOT);
    }

    public void requireSpace(Long spaceId, User actor, String operation) {
        String role = spaceRole(spaceId, actor);
        boolean allowed = switch (operation) {
            case "VIEW" -> role != null;
            case "EDIT" -> Set.of("EDITOR", "ADMIN").contains(role == null ? "" : role);
            case "MANAGE" -> "ADMIN".equals(role);
            default -> false;
        };
        ThrowUtils.throwIf(!allowed, ErrorCode.NOT_FOUND_ERROR);
    }

    public Picture requirePicture(Long id, User actor, String operation) {
        Picture picture = pictures.selectById(id);
        ThrowUtils.throwIf(picture == null || picture.getDeletedAt() != null, ErrorCode.NOT_FOUND_ERROR);
        boolean owner = actor != null && actor.getId().equals(picture.getOwnerUserId());
        boolean platformAdmin = actor != null && "ADMIN".equals(actor.getRole());
        boolean moderationView = platformAdmin && "PUBLIC".equals(picture.getVisibility())
                && "PENDING".equals(picture.getReviewState());
        boolean machinePass = validMachineModeration(picture);
        String role = spaceRole(picture.getSpaceId(), actor);
        boolean allowed = switch (operation) {
            case "VIEW" -> owner || moderationView || role != null ||
                    (machinePass && "PUBLIC".equals(picture.getVisibility()) && "APPROVED".equals(picture.getReviewState()));
            case "CONTENT" -> (platformAdmin && "PENDING".equals(picture.getReviewState()))
                    || (machinePass && (owner || role != null
                    || ("PUBLIC".equals(picture.getVisibility()) && "APPROVED".equals(picture.getReviewState()))));
            case "REFERENCE" -> machinePass && (owner || role != null ||
                    ("PUBLIC".equals(picture.getVisibility()) && "APPROVED".equals(picture.getReviewState())));
            case "EDIT" -> owner || platformAdmin || "EDITOR".equals(role) || "ADMIN".equals(role);
            case "DELETE" -> owner || "ADMIN".equals(role) || platformAdmin;
            case "PUBLISH" -> owner;
            default -> false;
        };
        ThrowUtils.throwIf(!allowed, ErrorCode.NOT_FOUND_ERROR);
        return picture;
    }

    /**
     * Batched picture authorization eliminating N+1 queries on gallery list and internal catalog endpoints.
     * Preserves the exact input ID order and silently drops inaccessible rows (non-enumerating).
     */
    public List<Picture> filterAuthorizedPictures(List<Long> ids, User actor, String operation) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<Long> distinctIds = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (distinctIds.isEmpty()) {
            return List.of();
        }
        List<Picture> fetched = pictures.selectBatchIds(distinctIds);
        if (fetched == null || fetched.isEmpty()) {
            return List.of();
        }
        Map<Long, Picture> byId = new HashMap<>(fetched.size() * 2);
        Set<Long> spaceIds = new HashSet<>();
        for (Picture p : fetched) {
            if (p != null && p.getId() != null && p.getDeletedAt() == null) {
                byId.put(p.getId(), p);
                if (p.getSpaceId() != null) {
                    spaceIds.add(p.getSpaceId());
                }
            }
        }
        Map<Long, String> spaceRoles = batchSpaceRoles(spaceIds, actor);
        List<Picture> allowed = new ArrayList<>(ids.size());
        for (Long id : ids) {
            Picture picture = byId.get(id);
            if (picture != null && isAllowed(picture, actor, operation, spaceRoles.get(picture.getSpaceId()))) {
                allowed.add(picture);
            }
        }
        return allowed;
    }

    private Map<Long, String> batchSpaceRoles(Set<Long> spaceIds, User actor) {
        if (spaceIds.isEmpty() || actor == null) {
            return Map.of();
        }
        List<Space> spaceRows = spaces.selectBatchIds(spaceIds);
        Map<Long, String> roles = new HashMap<>();
        List<Long> nonOwnedSpaceIds = new ArrayList<>();
        for (Space space : spaceRows) {
            if (space == null || space.getDeletedAt() != null) continue;
            if (actor.getId().equals(space.getOwnerUserId())) {
                roles.put(space.getId(), "ADMIN");
            } else {
                nonOwnedSpaceIds.add(space.getId());
            }
        }
        if (!nonOwnedSpaceIds.isEmpty()) {
            String placeholders = String.join(",", Collections.nCopies(nonOwnedSpaceIds.size(), "?"));
            List<Object> args = new ArrayList<>(nonOwnedSpaceIds.size() + 1);
            args.add(actor.getId());
            args.addAll(nonOwnedSpaceIds);
            jdbc.query("SELECT space_id, space_role FROM core.space_user WHERE user_id=? AND space_id IN (" + placeholders + ")",
                    rs -> {
                        String role = rs.getString("space_role");
                        if (role != null) {
                            roles.put(rs.getLong("space_id"), role.toUpperCase(Locale.ROOT));
                        }
                    }, args.toArray());
        }
        return roles;
    }

    private boolean isAllowed(Picture picture, User actor, String operation, String role) {
        boolean owner = actor != null && actor.getId().equals(picture.getOwnerUserId());
        boolean platformAdmin = actor != null && "ADMIN".equals(actor.getRole());
        boolean moderationView = platformAdmin && "PUBLIC".equals(picture.getVisibility())
                && "PENDING".equals(picture.getReviewState());
        boolean machinePass = validMachineModeration(picture);
        return switch (operation) {
            case "VIEW" -> owner || moderationView || role != null ||
                    (machinePass && "PUBLIC".equals(picture.getVisibility()) && "APPROVED".equals(picture.getReviewState()));
            case "CONTENT" -> (platformAdmin && "PENDING".equals(picture.getReviewState()))
                    || (machinePass && (owner || role != null
                    || ("PUBLIC".equals(picture.getVisibility()) && "APPROVED".equals(picture.getReviewState()))));
            case "REFERENCE" -> machinePass && (owner || role != null ||
                    ("PUBLIC".equals(picture.getVisibility()) && "APPROVED".equals(picture.getReviewState())));
            case "EDIT" -> owner || platformAdmin || "EDITOR".equals(role) || "ADMIN".equals(role);
            case "DELETE" -> owner || "ADMIN".equals(role) || platformAdmin;
            case "PUBLISH" -> owner;
            default -> false;
        };
    }

    public boolean validMachineModeration(Picture picture) {
        return picture != null
                && "PASS".equals(picture.getModerationState())
                && Objects.equals(picture.getResourceVersion(), picture.getModeratedResourceVersion())
                && Objects.equals(contentSafety.getPolicyVersion(), picture.getModerationPolicyVersion());
    }
}
