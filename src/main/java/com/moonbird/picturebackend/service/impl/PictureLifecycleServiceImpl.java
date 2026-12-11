package com.moonbird.picturebackend.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import com.moonbird.picturebackend.config.PictureUploadProperties;
import com.moonbird.picturebackend.model.dto.picture.PictureUploadRequest;
import com.moonbird.picturebackend.model.entity.Picture;
import com.moonbird.picturebackend.model.entity.Space;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.model.enums.PictureReviewStatusEnum;
import com.moonbird.picturebackend.model.vo.PictureVO;
import com.moonbird.picturebackend.manager.CosManager;
import com.moonbird.picturebackend.moderation.ContentModerationService;
import com.moonbird.picturebackend.moderation.ModerationDecision;
import com.moonbird.picturebackend.moderation.ModerationRequest;
import com.moonbird.picturebackend.moderation.ModerationScene;
import com.moonbird.picturebackend.service.PictureLifecycleService;
import com.moonbird.picturebackend.service.PictureService;
import com.moonbird.picturebackend.service.SpaceService;
import com.moonbird.picturebackend.service.UserService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import jakarta.annotation.Resource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Implementation of the approved Stage C picture lifecycle.
 *
 * <p>State machine (final contract columns):
 * <pre>
 * PRIVATE / NOT_SUBMITTED --owner publish--> PUBLIC / PENDING
 * PUBLIC / PENDING --admin approve--> PUBLIC / APPROVED
 * PUBLIC / PENDING --admin reject--> PUBLIC / REJECTED
 * PUBLIC / REJECTED --owner publish--> PUBLIC / PENDING
 * </pre>
 */
@Service
public class PictureLifecycleServiceImpl implements PictureLifecycleService {

    private static final String OPERATION_REVIEW = "PICTURE_REVIEW";
    private static final String OPERATION_GENERATED = "CREATE_GENERATED_PICTURE";
    private static final String OPERATION_EXTERNAL_IMPORT = "CREATE_EXTERNAL_IMPORTED_PICTURE";

    private static final String STATE_NOT_SUBMITTED = "NOT_SUBMITTED";
    private static final String STATE_PENDING = "PENDING";
    private static final String STATE_APPROVED = "APPROVED";
    private static final String STATE_REJECTED = "REJECTED";

    @Resource
    private PictureService pictureService;

    @Resource
    private UserService userService;

    @Resource
    private SpaceService spaceService;

    @Resource
    private JdbcTemplate jdbcTemplate;

    @Resource
    private com.moonbird.picturebackend.service.ResourceAuthorizationService authorization;

    @Resource
    private PictureUploadProperties uploadProperties;

    @Resource
    private ContentModerationService contentModerationService;

    @Resource
    private CosManager cosManager;

    @Resource
    private TransactionTemplate transactionTemplate;

    @Resource
    private com.moonbird.picturebackend.mq.PictureOutboxService outboxService;

    @Resource
    private com.moonbird.picturebackend.cache.PublicPictureCacheManager publicPictureCacheManager;

    @Override
    public Picture publish(Long pictureId, User actor) {
        // 1. Read snapshot and validate state OUTSIDE any DB transaction/row lock.
        Picture snapshot = requireOwnedPicture(pictureId, actor);
        ThrowUtils.throwIf(!(STATE_NOT_SUBMITTED.equals(snapshot.getReviewState())
                        || STATE_REJECTED.equals(snapshot.getReviewState())),
                ErrorCode.CONFLICT_ERROR, "当前图片状态不能提交审核");
        Long expectedVersion = snapshot.getResourceVersion();

        // 2. Perform slow COS download and remote IMS moderation completely outside DB tx.
        byte[] controlledBytes;
        try (var object = cosManager.getObject(snapshot.getObjectKey());
             var stream = object.getObjectContent()) {
            controlledBytes = stream.readAllBytes();
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.SAFETY_SERVICE_UNAVAILABLE, "无法取得受控图片进行发布审核");
        }
        var publicationRequest = new ModerationRequest(actor.getId(), ModerationScene.PUBLICATION,
                Long.toString(pictureId), pictureId, expectedVersion,
                sha256Bytes(controlledBytes), mediaType(snapshot.getPicFormat()), controlledBytes);
        var publication = contentModerationService.assessAndRecord(publicationRequest);
        ThrowUtils.throwIf(publication.result().decision() == ModerationDecision.BLOCK,
                ErrorCode.CONTENT_BLOCKED);
        ThrowUtils.throwIf(publication.result().decision() == ModerationDecision.REVIEW,
                ErrorCode.CONTENT_REVIEW_REQUIRED);
        ThrowUtils.throwIf(!publication.result().allowsProceeding(), ErrorCode.SAFETY_SERVICE_UNAVAILABLE);

        // 3. Short DB transaction: re-lock, verify resource_version did not change, and transition state.
        return transactionTemplate.execute(status -> {
            jdbcTemplate.queryForList("SELECT id FROM core.picture WHERE id=? FOR UPDATE", pictureId);
            Picture current = requireOwnedPicture(pictureId, actor);
            ThrowUtils.throwIf(!Objects.equals(expectedVersion, current.getResourceVersion()),
                    ErrorCode.CONFLICT_ERROR, "图片内容已变更，请重新提交审核");
            ThrowUtils.throwIf(!(STATE_NOT_SUBMITTED.equals(current.getReviewState())
                            || STATE_REJECTED.equals(current.getReviewState())),
                    ErrorCode.CONFLICT_ERROR, "当前图片状态不能提交审核");
            Picture update = new Picture();
            update.setId(pictureId);
            update.setVisibility("PUBLIC");
            update.setReviewState(STATE_PENDING);
            update.setReviewStatus(PictureReviewStatusEnum.REVIEWING.getValue());
            update.setReviewMessage(null);
            update.setReviewerId(null);
            update.setReviewTime(null);
            ThrowUtils.throwIf(!pictureService.updateById(update), ErrorCode.OPERATION_ERROR);
            Picture published = pictureService.getById(pictureId);
            outboxService.recordEvent(
                    com.moonbird.picturebackend.mq.PictureEventConstants.ROUTING_VISIBILITY_CHANGED,
                    published, List.of());
            return published;
        });
    }

    @Override
    @Transactional
    public Picture review(Long pictureId, String decision, String message, User reviewer, String idempotencyKey) {
        ThrowUtils.throwIf(!userService.isAdmin(reviewer), ErrorCode.FORBIDDEN_ERROR, "仅管理员可以审核");
        String normalizedDecision = decision == null ? "" : decision.toUpperCase(Locale.ROOT);
        ThrowUtils.throwIf(!List.of(STATE_APPROVED, STATE_REJECTED).contains(normalizedDecision),
                ErrorCode.PARAMS_ERROR, "decision 仅支持 APPROVED 或 REJECTED");
        String requestHash = sha256Text(pictureId + ":" + normalizedDecision + ":" + StrUtil.nullToEmpty(message));

        Long existingResourceId = beginIdempotency(idempotencyKey, OPERATION_REVIEW, reviewer.getId(), requestHash);
        if (existingResourceId != null) {
            return requirePicture(existingResourceId);
        }

        jdbcTemplate.queryForList("SELECT id FROM core.picture WHERE id=? FOR UPDATE", pictureId);
        Picture picture = requirePicture(pictureId);
        ThrowUtils.throwIf(!STATE_PENDING.equals(picture.getReviewState()),
                ErrorCode.CONFLICT_ERROR, "仅待审核图片可以审核");

        Picture update = new Picture();
        update.setId(pictureId);
        // Rejection keeps PUBLIC visibility per the approved contract (PUBLIC + REJECTED).
        update.setVisibility("PUBLIC");
        update.setReviewState(normalizedDecision);
        update.setReviewStatus(STATE_APPROVED.equals(normalizedDecision)
                ? PictureReviewStatusEnum.PASS.getValue()
                : PictureReviewStatusEnum.REJECT.getValue());
        update.setReviewMessage(message);
        update.setReviewerId(reviewer.getId());
        update.setReviewTime(new java.util.Date());
        ThrowUtils.throwIf(!pictureService.updateById(update), ErrorCode.OPERATION_ERROR);

        jdbcTemplate.update("""
                INSERT INTO core.picture_review (picture_id, reviewer_user_id, decision, message)
                VALUES (?, ?, ?, ?)
                """, pictureId, reviewer.getId(), normalizedDecision, message);

        completeIdempotency(idempotencyKey, pictureId);
        Picture reviewed = pictureService.getById(pictureId);
        outboxService.recordEvent(
                com.moonbird.picturebackend.mq.PictureEventConstants.ROUTING_VISIBILITY_CHANGED,
                reviewed, List.of());
        publicPictureCacheManager.evictPublicGalleryAfterCommit();
        publicPictureCacheManager.evictPictureDetailAfterCommit(pictureId);
        return reviewed;
    }

    @Override
    public void favorite(Long pictureId, User actor) {
        requireAccessiblePicture(pictureId, actor);
        jdbcTemplate.update("""
                INSERT INTO core.user_picture_favorite (user_id, picture_id)
                VALUES (?, ?) ON CONFLICT (user_id, picture_id) DO NOTHING
                """, actor.getId(), pictureId);
    }

    @Override
    public void unfavorite(Long pictureId, User actor) {
        requirePicture(pictureId);
        boolean alreadyFavorited = hasFavorite(actor.getId(), pictureId);
        // A user can always remove their own relation; otherwise the picture must
        // be accessible, keeping the resource non-enumerable.
        if (!alreadyFavorited) requireAccessiblePicture(pictureId, actor);
        jdbcTemplate.update("DELETE FROM core.user_picture_favorite WHERE user_id = ? AND picture_id = ?",
                actor.getId(), pictureId);
    }

    @Override
    public Page<PictureVO> publicPictures(long current, long size) {
        var result = queryPublicPictures(new PublicGalleryQuery(current, size, null, null, null, null, null));
        Page<PictureVO> page = new Page<>(result.page(), result.pageSize(), result.total());
        page.setRecords(result.records());
        return page;
    }

    @Override
    public com.moonbird.picturebackend.cache.PublicPicturePageResult queryPublicPictures(PublicGalleryQuery query) {
        long safePage = Math.max(1L, query.page());
        long safeSize = Math.min(Math.max(1L, query.pageSize()), 100L);
        PublicGalleryQuery normalized = new PublicGalleryQuery(
                safePage, safeSize,
                StrUtil.isBlank(query.category()) ? null : query.category().trim(),
                query.tags() == null || query.tags().isEmpty() ? null : query.tags(),
                StrUtil.isBlank(query.keyword()) ? null : query.keyword().trim(),
                query.cursorCreatedAt(), query.cursorId());
        String policyVersion = contentModerationService.policyVersion();
        return publicPictureCacheManager.getOrLoadPublicPage(
                normalized.cacheSignature(policyVersion),
                () -> queryPublicPicturesFromDb(normalized, policyVersion));
    }

    private com.moonbird.picturebackend.cache.PublicPicturePageResult queryPublicPicturesFromDb(
            PublicGalleryQuery query, String policyVersion) {
        StringBuilder where = new StringBuilder(
                "visibility = 'PUBLIC' AND review_status = 'APPROVED'"
                        + " AND moderation_state = 'PASS'"
                        + " AND moderated_resource_version = resource_version"
                        + " AND moderation_policy_version = ?"
                        + " AND deleted_at IS NULL");
        List<Object> baseArgs = new java.util.ArrayList<>();
        baseArgs.add(policyVersion);

        if (query.category() != null) {
            where.append(" AND category = ?");
            baseArgs.add(query.category());
        }
        if (query.tags() != null) {
            where.append(" AND tags @> ?::jsonb");
            baseArgs.add(cn.hutool.json.JSONUtil.toJsonStr(query.tags()));
        }
        if (query.keyword() != null) {
            String escaped = escapeLike(query.keyword());
            where.append(" AND (name ILIKE ? ESCAPE '\\' OR introduction ILIKE ? ESCAPE '\\')");
            baseArgs.add("%" + escaped + "%");
            baseArgs.add("%" + escaped + "%");
        }

        boolean cursorMode = query.cursorCreatedAt() != null && query.cursorId() != null;
        long total = -1L;
        if (!cursorMode) {
            Long counted = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM core.picture WHERE " + where, Long.class, baseArgs.toArray());
            total = counted == null ? 0L : counted;
            if (total == 0L) {
                return new com.moonbird.picturebackend.cache.PublicPicturePageResult(
                        List.of(), query.page(), query.pageSize(), 0L, null, null, false);
            }
        }

        List<Picture> rows;
        long offset = (query.page() - 1L) * query.pageSize();
        if (cursorMode) {
            List<Object> args = new java.util.ArrayList<>(baseArgs);
            args.add(Timestamp.from(query.cursorCreatedAt()));
            args.add(query.cursorId());
            args.add(query.pageSize() + 1L);
            String sql = "SELECT " + PUBLIC_PICTURE_COLUMNS + " FROM core.picture WHERE " + where
                    + " AND (created_at, id) < (?, ?)"
                    + " ORDER BY created_at DESC, id DESC LIMIT ?";
            rows = jdbcTemplate.query(sql, PUBLIC_PICTURE_ROW_MAPPER, args.toArray());
        } else if (offset >= 1000L) {
            // Deep pagination: deferred join scanning only the partial index for IDs before heap fetch.
            List<Object> args = new java.util.ArrayList<>(baseArgs);
            args.add(query.pageSize());
            args.add(offset);
            String sql = "SELECT " + PUBLIC_PICTURE_COLUMNS_P + " FROM core.picture p JOIN ("
                    + "SELECT id FROM core.picture WHERE " + where
                    + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?"
                    + ") sub ON p.id = sub.id ORDER BY p.created_at DESC, p.id DESC";
            rows = jdbcTemplate.query(sql, PUBLIC_PICTURE_ROW_MAPPER, args.toArray());
        } else {
            List<Object> args = new java.util.ArrayList<>(baseArgs);
            args.add(query.pageSize());
            args.add(offset);
            String sql = "SELECT " + PUBLIC_PICTURE_COLUMNS + " FROM core.picture WHERE " + where
                    + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?";
            rows = jdbcTemplate.query(sql, PUBLIC_PICTURE_ROW_MAPPER, args.toArray());
        }

        boolean hasMore;
        if (cursorMode) {
            hasMore = rows.size() > query.pageSize();
            if (hasMore) {
                rows = rows.subList(0, (int) query.pageSize());
            }
        } else {
            hasMore = offset + rows.size() < total;
        }

        Instant nextCreatedAt = null;
        Long nextId = null;
        if (!rows.isEmpty()) {
            Picture last = rows.getLast();
            if (last.getCreatedAt() != null) {
                nextCreatedAt = last.getCreatedAt().toInstant();
                nextId = last.getId();
            }
        }

        List<PictureVO> vos = rows.stream().map(PictureVO::objToVo).toList();
        return new com.moonbird.picturebackend.cache.PublicPicturePageResult(
                vos, query.page(), query.pageSize(), Math.max(0L, total), nextCreatedAt, nextId, hasMore);
    }

    private static String escapeLike(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static final String PUBLIC_PICTURE_COLUMNS =
            "id, name, introduction, category, tags::text AS tags, pic_size, pic_width, pic_height, pic_scale,"
                    + " pic_format, pic_color, owner_user_id, space_id, object_key, thumbnail_object_key,"
                    + " pic_hash, source_type, storage_location, visibility, review_status, resource_version,"
                    + " moderation_state, moderated_resource_version, moderation_policy_version, moderated_at,"
                    + " created_at, updated_at";

    private static final String PUBLIC_PICTURE_COLUMNS_P =
            "p.id, p.name, p.introduction, p.category, p.tags::text AS tags, p.pic_size, p.pic_width, p.pic_height, p.pic_scale,"
                    + " p.pic_format, p.pic_color, p.owner_user_id, p.space_id, p.object_key, p.thumbnail_object_key,"
                    + " p.pic_hash, p.source_type, p.storage_location, p.visibility, p.review_status, p.resource_version,"
                    + " p.moderation_state, p.moderated_resource_version, p.moderation_policy_version, p.moderated_at,"
                    + " p.created_at, p.updated_at";

    private static final org.springframework.jdbc.core.RowMapper<Picture> PUBLIC_PICTURE_ROW_MAPPER = (rs, rowNum) -> {
        Picture p = new Picture();
        p.setId(rs.getLong("id"));
        p.setName(rs.getString("name"));
        p.setIntroduction(rs.getString("introduction"));
        p.setCategory(rs.getString("category"));
        p.setTags(rs.getString("tags"));
        p.setPicSize((Long) rs.getObject("pic_size"));
        p.setPicWidth((Integer) rs.getObject("pic_width"));
        p.setPicHeight((Integer) rs.getObject("pic_height"));
        p.setPicScale((Double) rs.getObject("pic_scale"));
        p.setPicFormat(rs.getString("pic_format"));
        p.setPicColor(rs.getString("pic_color"));
        p.setOwnerUserId((Long) rs.getObject("owner_user_id"));
        p.setSpaceId((Long) rs.getObject("space_id"));
        p.setObjectKey(rs.getString("object_key"));
        p.setThumbnailObjectKey(rs.getString("thumbnail_object_key"));
        p.setPicHash(rs.getString("pic_hash"));
        p.setSourceType(rs.getString("source_type"));
        p.setStorageLocation(rs.getString("storage_location"));
        p.setVisibility(rs.getString("visibility"));
        p.setReviewState(rs.getString("review_status"));
        p.setResourceVersion((Long) rs.getObject("resource_version"));
        p.setModerationState(rs.getString("moderation_state"));
        p.setModeratedResourceVersion((Long) rs.getObject("moderated_resource_version"));
        p.setModerationPolicyVersion(rs.getString("moderation_policy_version"));
        Timestamp modAt = rs.getTimestamp("moderated_at");
        if (modAt != null) p.setModeratedAt(new java.util.Date(modAt.getTime()));
        Timestamp createdAt = rs.getTimestamp("created_at");
        if (createdAt != null) p.setCreatedAt(new java.util.Date(createdAt.getTime()));
        Timestamp updatedAt = rs.getTimestamp("updated_at");
        if (updatedAt != null) p.setUpdatedAt(new java.util.Date(updatedAt.getTime()));
        return p;
    };

    @Override
    public Picture createGenerated(MultipartFile file, String name, Long spaceId, User actor, String idempotencyKey,
                                   Provenance provenance)
            throws Exception {
        requireWithinUploadLimit(file, "生成图片文件为空");
        ThrowUtils.throwIf(actor == null, ErrorCode.NOT_LOGIN_ERROR);
        Provenance effectiveProvenance = provenance == null
                ? new Provenance(null, null, null, null, null, null, null) : provenance;
        validateProvenanceAll(effectiveProvenance);
        byte[] bytes = file.getBytes();
        String contentHash = sha256Bytes(bytes);
        String requestHash = sha256Bytes(bytes, actor.getId() + ":" + StrUtil.nullToEmpty(name) + ":" + spaceId);

        if (spaceId != null) {
            authorization.requireSpace(spaceId, actor, "EDIT");
        }

        // Short tx 1: claim PROCESSING slot and release DB connection before remote IMS/COS I/O.
        Long existingResourceId = transactionTemplate.execute(
                status -> beginIdempotency(idempotencyKey, OPERATION_GENERATED, actor.getId(), requestHash));
        if (existingResourceId != null) {
            return requirePicture(existingResourceId);
        }

        try {
            // Same-owner hash dedupe: return the existing record without rewriting its
            // source type. This distinguishes "new" from "dedupe-hit" for AI saves.
            Picture duplicate = pictureService.lambdaQuery()
                    .eq(Picture::getOwnerUserId, actor.getId())
                    .eq(Picture::getPicHash, contentHash)
                    .isNull(Picture::getDeletedAt)
                    .one();
            if (duplicate != null) {
                transactionTemplate.executeWithoutResult(status -> completeIdempotency(idempotencyKey, duplicate.getId()));
                return duplicate;
            }

            PictureUploadRequest request = new PictureUploadRequest();
            request.setPicName(name);
            request.setSpaceId(spaceId);
            request.setModerationScene(ModerationScene.GENERATED_IMAGE.name());
            // Runs IMS moderation + COS upload OUTSIDE outer DB tx, then commits core.picture in short tx.
            var outcome = pictureService.uploadPictureOutcome(file, request, actor);
            PictureVO uploaded = outcome.picture();

            // Short tx 2: finalize source_type, provenance, and mark idempotency SUCCEEDED.
            return transactionTemplate.execute(status -> {
                Picture picture = requirePicture(uploaded.getId());
                if (outcome.created()) {
                    boolean updated = pictureService.lambdaUpdate().eq(Picture::getId, picture.getId())
                            .set(Picture::getSourceType, "AI_GENERATED")
                            .set(Picture::getVisibility, "PRIVATE")
                            .set(Picture::getReviewState, STATE_NOT_SUBMITTED).update();
                    ThrowUtils.throwIf(!updated, ErrorCode.OPERATION_ERROR);
                    insertProvenance(picture.getId(), true, effectiveProvenance);
                }
                completeIdempotency(idempotencyKey, picture.getId());
                return pictureService.getById(picture.getId());
            });
        } catch (Throwable failure) {
            releaseProcessingIdempotency(idempotencyKey);
            throw failure;
        }
    }

    @Override
    public Picture createImported(MultipartFile file, String provider, String assetId, String name,
                                  Long spaceId, User actor, String idempotencyKey) throws Exception {
        requireWithinUploadLimit(file, "外部图片文件为空");
        ThrowUtils.throwIf(actor == null, ErrorCode.NOT_LOGIN_ERROR);
        String normalizedProvider = provider == null ? "" : provider.trim().toUpperCase(Locale.ROOT);
        String normalizedAssetId = assetId == null ? "" : assetId.trim();
        ThrowUtils.throwIf(!"PEXELS".equals(normalizedProvider), ErrorCode.PARAMS_ERROR,
                "不支持的外部图片供应商");
        ThrowUtils.throwIf(!normalizedAssetId.matches("[1-9][0-9]{0,31}"), ErrorCode.PARAMS_ERROR,
                "外部图片 assetId 不合法");
        ThrowUtils.throwIf(name != null && name.length() > 128, ErrorCode.PARAMS_ERROR, "图片名称过长");
        Provenance importProvenance = new Provenance(normalizedProvider, normalizedAssetId, null, null, null, null, null);
        validateProvenanceAll(importProvenance);

        byte[] bytes = file.getBytes();
        String contentHash = sha256Bytes(bytes);
        String requestHash = sha256Bytes(bytes, actor.getId() + ":" + normalizedProvider + ":"
                + normalizedAssetId + ":" + StrUtil.nullToEmpty(name) + ":" + spaceId);

        if (spaceId != null) {
            authorization.requireSpace(spaceId, actor, "EDIT");
        }
        Long existingResourceId = transactionTemplate.execute(status ->
                beginIdempotency(idempotencyKey, OPERATION_EXTERNAL_IMPORT, actor.getId(), requestHash));
        if (existingResourceId != null) {
            return requirePicture(existingResourceId);
        }

        try {
            Picture duplicate = pictureService.lambdaQuery()
                    .eq(Picture::getOwnerUserId, actor.getId())
                    .eq(Picture::getPicHash, contentHash)
                    .isNull(Picture::getDeletedAt)
                    .one();
            if (duplicate != null) {
                transactionTemplate.executeWithoutResult(status -> completeIdempotency(idempotencyKey, duplicate.getId()));
                return duplicate;
            }

            PictureUploadRequest request = new PictureUploadRequest();
            request.setPicName(name);
            request.setSpaceId(spaceId);
            request.setModerationScene(ModerationScene.CONTROLLED_IMPORT.name());
            var outcome = pictureService.uploadPictureOutcome(file, request, actor);

            return transactionTemplate.execute(status -> {
                Picture picture = requirePicture(outcome.picture().getId());
                if (outcome.created()) {
                    boolean updated = pictureService.lambdaUpdate().eq(Picture::getId, picture.getId())
                            .set(Picture::getSourceType, "URL_IMPORT")
                            .set(Picture::getVisibility, "PRIVATE")
                            .set(Picture::getReviewState, STATE_NOT_SUBMITTED).update();
                    ThrowUtils.throwIf(!updated, ErrorCode.OPERATION_ERROR);
                    insertProvenance(picture.getId(), false, importProvenance);
                }
                completeIdempotency(idempotencyKey, picture.getId());
                return pictureService.getById(picture.getId());
            });
        } catch (Throwable failure) {
            releaseProcessingIdempotency(idempotencyKey);
            throw failure;
        }
    }

    private void requireWithinUploadLimit(MultipartFile file, String emptyMessage) {
        ThrowUtils.throwIf(file == null || file.isEmpty(), ErrorCode.PARAMS_ERROR, emptyMessage);
        ThrowUtils.throwIf(file.getSize() > uploadProperties.getMaxImageSize().toBytes(),
                ErrorCode.PARAMS_ERROR,
                "图片大小不能超过 " + uploadProperties.getMaxImageSize().toMegabytes() + "MB");
    }

    // ------------------------------------------------------------------
    // authorization helpers
    // ------------------------------------------------------------------

    private Picture requireOwnedPicture(Long pictureId, User actor) {
        Picture picture = requirePicture(pictureId);
        ThrowUtils.throwIf(actor == null || !actor.getId().equals(picture.getOwnerUserId()),
                ErrorCode.NOT_FOUND_ERROR);
        return picture;
    }

    private void requireAccessiblePicture(Long pictureId, User actor) {
        authorization.requirePicture(pictureId, actor, "VIEW");
    }

    private boolean isOwner(User actor, Long pictureId) {
        Picture picture = pictureService.getById(pictureId);
        return picture != null && actor != null && actor.getId().equals(picture.getOwnerUserId());
    }

    private boolean isPublicApproved(Long pictureId) {
        Picture picture = pictureService.getById(pictureId);
        return picture != null && "PUBLIC".equals(picture.getVisibility())
                && STATE_APPROVED.equals(picture.getReviewState())
                && authorization.validMachineModeration(picture);
    }

    private boolean hasFavorite(Long userId, Long pictureId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT 1 FROM core.user_picture_favorite WHERE user_id = ? AND picture_id = ?",
                userId, pictureId);
        return !rows.isEmpty();
    }

    private Picture requirePicture(Long pictureId) {
        ThrowUtils.throwIf(pictureId == null || pictureId <= 0, ErrorCode.PARAMS_ERROR);
        Picture picture = pictureService.getById(pictureId);
        ThrowUtils.throwIf(picture == null || picture.getDeletedAt() != null, ErrorCode.NOT_FOUND_ERROR);
        return picture;
    }

    // ------------------------------------------------------------------
    // idempotency
    // ------------------------------------------------------------------

    /**
     * Claims the idempotency slot for the given (key, operation, actor, request
     * hash). Returns the resource id of a previously succeeded, identical
     * request; returns {@code null} when this call owns the PROCESSING slot and
     * must proceed. Any mismatch raises a conflict instead of a raw unique
     * constraint violation.
     */
    private Long beginIdempotency(String key, String operation, Long actorId, String requestHash) {
        ThrowUtils.throwIf(StrUtil.isBlank(key) || key.length() > 128, ErrorCode.PARAMS_ERROR, "缺少合法幂等键");
        Long existing = readIdempotency(key, operation, actorId, requestHash);
        if (existing != null) {
            return existing;
        }
        int inserted = jdbcTemplate.update("""
                INSERT INTO core.internal_idempotency
                    (idempotency_key, operation, actor_user_id, request_hash, status, expires_at)
                VALUES (?, ?, ?, ?, 'PROCESSING', ?)
                ON CONFLICT (idempotency_key) DO NOTHING
                """, key, operation, actorId, requestHash, OffsetDateTime.now().plusDays(1));
        if (inserted == 1) {
            // We own the PROCESSING slot.
            return null;
        }
        // Lost the race: the other transaction just claimed or committed the slot.
        return readIdempotency(key, operation, actorId, requestHash);
    }

    /**
     * Reads the idempotency slot and either returns the succeeded resource id or
     * throws a stable conflict. A blank/absent slot returns null so the caller
     * may attempt the insert.
     */
    private Long readIdempotency(String key, String operation, Long actorId, String requestHash) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT operation, actor_user_id, request_hash, resource_id, status, expires_at
                FROM core.internal_idempotency WHERE idempotency_key = ?
                """, key);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> row = rows.get(0);
        String status = (String) row.get("status");
        Object expiresRaw = row.get("expires_at");
        if (!"PROCESSING".equals(status) && isExpired(expiresRaw)) {
            jdbcTemplate.update("""
                    DELETE FROM core.internal_idempotency
                    WHERE idempotency_key = ? AND status <> 'PROCESSING' AND expires_at <= now()
                    """, key);
            return null;
        }
        String storedOperation = (String) row.get("operation");
        Object storedActor = row.get("actor_user_id");
        String storedHash = (String) row.get("request_hash");

        boolean sameOperation = operation.equals(storedOperation);
        boolean sameActor = storedActor != null && storedActor.toString().equals(String.valueOf(actorId));
        boolean sameHash = requestHash.equals(storedHash);
        ThrowUtils.throwIf(!sameOperation || !sameActor || !sameHash,
                ErrorCode.CONFLICT_ERROR, "同一幂等键不能用于不同操作、用户或请求");

        if ("SUCCEEDED".equals(status)) {
            Object resourceId = row.get("resource_id");
            return resourceId == null ? null : ((Number) resourceId).longValue();
        }
        // PROCESSING: a concurrent identical request is still in flight.
        throw new BusinessException(ErrorCode.CONFLICT_ERROR, "请求正在处理中，请稍后重试");
    }

    private boolean isExpired(Object expiresRaw) {
        if (expiresRaw instanceof Timestamp ts) {
            return ts.toInstant().isBefore(Instant.now());
        }
        if (expiresRaw instanceof OffsetDateTime odt) {
            return odt.toInstant().isBefore(Instant.now());
        }
        return false;
    }

    private void releaseProcessingIdempotency(String key) {
        try {
            transactionTemplate.executeWithoutResult(status -> jdbcTemplate.update("""
                    DELETE FROM core.internal_idempotency
                    WHERE idempotency_key = ? AND status = 'PROCESSING'
                    """, key));
        } catch (RuntimeException ignored) {
            // Best-effort cleanup when outer failure already rolled back.
        }
    }

    @Scheduled(fixedDelayString = "${app.idempotency-cleanup.interval-ms:3600000}",
            initialDelayString = "${app.idempotency-cleanup.initial-delay-ms:600000}")
    public void purgeExpiredIdempotency() {
        jdbcTemplate.update("""
                DELETE FROM core.internal_idempotency
                WHERE expires_at <= now() AND status <> 'PROCESSING'
                """);
    }

    private void completeIdempotency(String key, Long resourceId) {
        jdbcTemplate.update("""
                UPDATE core.internal_idempotency SET resource_id = ?, status = 'SUCCEEDED'
                WHERE idempotency_key = ? AND status = 'PROCESSING'
                """, resourceId, key);
    }

    @Override
    public GeneratedRequestStatus generatedRequestStatus(String key,User actor){
        ThrowUtils.throwIf(StrUtil.isBlank(key) || actor==null,ErrorCode.PARAMS_ERROR);
        var rows=jdbcTemplate.queryForList("""
                SELECT status,resource_id FROM core.internal_idempotency
                WHERE idempotency_key=? AND operation=? AND actor_user_id=?
                """,key,OPERATION_GENERATED,actor.getId());
        ThrowUtils.throwIf(rows.isEmpty(),ErrorCode.NOT_FOUND_ERROR);
        var row=rows.getFirst();
        Object id=row.get("resource_id");
        return new GeneratedRequestStatus((String)row.get("status"),id==null?null:((Number)id).longValue());
    }

    // ------------------------------------------------------------------
    // hashing
    // ------------------------------------------------------------------

    private String sha256Text(String value) {
        return sha256Bytes(value.getBytes(StandardCharsets.UTF_8));
    }

    private String sha256Bytes(byte[] bytes) {
        return sha256Bytes(bytes, "");
    }

    private String sha256Bytes(byte[] bytes, String suffix) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(bytes);
            digest.update(suffix.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest());
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "无法计算请求摘要");
        }
    }

    private void insertProvenance(Long pictureId, boolean aiGenerated, Provenance provenance) {
        validateProvenanceAll(provenance);
        jdbcTemplate.update("""
                INSERT INTO core.picture_provenance
                    (picture_id, provider, provider_asset_id, model, provider_request_id,
                     conversation_id, turn_id, prompt_sha256, ai_generated, metadata)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, '{}'::jsonb)
                """, pictureId, provenance.provider(), provenance.providerAssetId(), provenance.model(),
                provenance.providerRequestId(), provenance.conversationId(), provenance.turnId(),
                provenance.promptSha256(), aiGenerated);
    }

    private void validateProvenanceAll(Provenance provenance) {
        validateProvenance(provenance.provider(), 64, "provider");
        validateProvenance(provenance.providerAssetId(), 256, "providerAssetId");
        validateProvenance(provenance.model(), 128, "model");
        validateProvenance(provenance.providerRequestId(), 128, "providerRequestId");
        if (provenance.promptSha256() != null && !provenance.promptSha256().matches("[0-9a-f]{64}")) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "promptSha256 不合法");
        }
    }

    private void validateProvenance(String value, int maxLength, String field) {
        if (value != null && (value.length() > maxLength || value.chars().anyMatch(Character::isISOControl))) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, field + " 不合法");
        }
    }

    private String mediaType(String format) {
        if (format == null || format.isBlank()) return "application/octet-stream";
        return "image/" + format.toLowerCase(Locale.ROOT).replace("jpg", "jpeg");
    }
}
