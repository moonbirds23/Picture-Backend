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

    public boolean validMachineModeration(Picture picture) {
        return picture != null
                && "PASS".equals(picture.getModerationState())
                && Objects.equals(picture.getResourceVersion(), picture.getModeratedResourceVersion())
                && Objects.equals(contentSafety.getPolicyVersion(), picture.getModerationPolicyVersion());
    }
}
