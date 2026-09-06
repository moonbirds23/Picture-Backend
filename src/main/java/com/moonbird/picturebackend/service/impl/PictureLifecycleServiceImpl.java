package com.moonbird.picturebackend.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import com.moonbird.picturebackend.model.dto.picture.PictureUploadRequest;
import com.moonbird.picturebackend.model.entity.Picture;
import com.moonbird.picturebackend.model.entity.Space;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.model.enums.PictureReviewStatusEnum;
import com.moonbird.picturebackend.model.vo.PictureVO;
import com.moonbird.picturebackend.service.PictureLifecycleService;
import com.moonbird.picturebackend.service.PictureService;
import com.moonbird.picturebackend.service.SpaceService;
import com.moonbird.picturebackend.service.UserService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import jakarta.annotation.Resource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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

    @Override
    @Transactional
    public Picture publish(Long pictureId, User actor) {
        jdbcTemplate.queryForList("SELECT id FROM core.picture WHERE id=? FOR UPDATE", pictureId);
        Picture picture = requireOwnedPicture(pictureId, actor);
        ThrowUtils.throwIf(!(STATE_NOT_SUBMITTED.equals(picture.getReviewState())
                        || STATE_REJECTED.equals(picture.getReviewState())),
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
        return pictureService.getById(pictureId);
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
        return pictureService.getById(pictureId);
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
        long safeCurrent = Math.max(1, current);
        long safeSize = Math.min(Math.max(1, size), 100);
        Page<Picture> page = pictureService.lambdaQuery()
                .eq(Picture::getVisibility, "PUBLIC")
                .eq(Picture::getReviewState, STATE_APPROVED)
                .isNull(Picture::getDeletedAt)
                .orderByDesc(Picture::getCreatedAt)
                .orderByDesc(Picture::getId)
                .page(new Page<>(safeCurrent, safeSize));
        Page<PictureVO> result = new Page<>(page.getCurrent(), page.getSize(), page.getTotal());
        result.setRecords(page.getRecords().stream().map(PictureVO::objToVo).toList());
        return result;
    }

    @Override
    @Transactional
    public Picture createGenerated(MultipartFile file, String name, Long spaceId, User actor, String idempotencyKey)
            throws Exception {
        ThrowUtils.throwIf(file == null || file.isEmpty(), ErrorCode.PARAMS_ERROR, "生成图片文件为空");
        byte[] bytes = file.getBytes();
        String contentHash = sha256Bytes(bytes);
        String requestHash = sha256Bytes(bytes, actor.getId() + ":" + StrUtil.nullToEmpty(name) + ":" + spaceId);

        if (spaceId != null) {
            authorization.requireSpace(spaceId, actor, "EDIT");
        }

        Long existingResourceId = beginIdempotency(idempotencyKey, OPERATION_GENERATED, actor.getId(), requestHash);
        if (existingResourceId != null) {
            return requirePicture(existingResourceId);
        }

        // Same-owner hash dedupe: return the existing record without rewriting its
        // source type. This distinguishes "new" from "dedupe-hit" for AI saves.
        Picture duplicate = pictureService.lambdaQuery()
                .eq(Picture::getOwnerUserId, actor.getId())
                .eq(Picture::getPicHash, contentHash)
                .isNull(Picture::getDeletedAt)
                .one();
        if (duplicate != null) {
            completeIdempotency(idempotencyKey, duplicate.getId());
            return duplicate;
        }

        PictureUploadRequest request = new PictureUploadRequest();
        request.setPicName(name);
        request.setSpaceId(spaceId);
        var outcome = pictureService.uploadPictureOutcome(file, request, actor);
        PictureVO uploaded = outcome.picture();

        Picture picture = requirePicture(uploaded.getId());
        if (outcome.created()) {
            picture.setSourceType("AI_GENERATED");
            picture.setVisibility("PRIVATE");
            picture.setReviewState(STATE_NOT_SUBMITTED);
            ThrowUtils.throwIf(!pictureService.updateById(picture), ErrorCode.OPERATION_ERROR);
        }

        completeIdempotency(idempotencyKey, picture.getId());
        return pictureService.getById(picture.getId());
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
                && STATE_APPROVED.equals(picture.getReviewState());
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
                SELECT operation, actor_user_id, request_hash, resource_id, status
                FROM core.internal_idempotency WHERE idempotency_key = ?
                """, key);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> row = rows.get(0);
        String storedOperation = (String) row.get("operation");
        Object storedActor = row.get("actor_user_id");
        String storedHash = (String) row.get("request_hash");
        String status = (String) row.get("status");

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
}
