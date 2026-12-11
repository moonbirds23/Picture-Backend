package com.moonbird.picturebackend.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.moonbird.picturebackend.cache.PublicPicturePageResult;
import com.moonbird.picturebackend.model.entity.Picture;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.model.vo.PictureVO;
import org.springframework.web.multipart.MultipartFile;

import java.time.Instant;
import java.util.List;

/**
 * Stage C picture lifecycle operations.
 */
public interface PictureLifecycleService {

    /**
     * Owner submits a picture for public review.
     * Allowed from {@code NOT_SUBMITTED} or {@code REJECTED}; becomes
     * {@code PUBLIC + PENDING}. Non-owner access is indistinguishable from a
     * missing resource.
     */
    Picture publish(Long pictureId, User actor);

    /**
     * Admin reviews a {@code PENDING} picture. Decision is appended to the
     * immutable {@code picture_review} history in the same transaction as the
     * state change. Idempotent on (key, operation, actor, request hash).
     */
    Picture review(Long pictureId, String decision, String message, User reviewer, String idempotencyKey);

    /**
     * Idempotently favorites an accessible picture.
     */
    void favorite(Long pictureId, User actor);

    /**
     * Idempotently removes a favorite.
     */
    void unfavorite(Long pictureId, User actor);

    /**
     * Public gallery page: fixed filter {@code PUBLIC + APPROVED} and not
     * deleted; cannot be overridden by the caller.
     */
    Page<PictureVO> publicPictures(long current, long size);

    record PublicGalleryQuery(long page, long pageSize, String category, List<String> tags,
                              String keyword, Instant cursorCreatedAt, Long cursorId) {
        public String cacheSignature(String policyVersion) {
            return "p=" + page + "|s=" + pageSize
                    + "|c=" + (category == null ? "" : category.trim())
                    + "|t=" + (tags == null ? "" : String.join(",", tags))
                    + "|k=" + (keyword == null ? "" : keyword.trim())
                    + "|cc=" + (cursorCreatedAt == null ? "" : cursorCreatedAt.toEpochMilli())
                    + "|ci=" + (cursorId == null ? "" : cursorId)
                    + "|pv=" + (policyVersion == null ? "" : policyVersion);
        }
    }

    PublicPicturePageResult queryPublicPictures(PublicGalleryQuery query);

    /**
     * Internal entry used by ai-agent to persist a generated picture. New rows
     * are {@code PRIVATE + NOT_SUBMITTED + AI_GENERATED}; a same-owner hash
     * hit returns the existing row without rewriting its source type.
     */
    default Picture createGenerated(MultipartFile file, String name, Long spaceId, User actor,
                                    String idempotencyKey) throws Exception {
        return createGenerated(file, name, spaceId, actor, idempotencyKey, new Provenance(null,null,null,null,null,null,null));
    }
    Picture createGenerated(MultipartFile file, String name, Long spaceId, User actor, String idempotencyKey,
                            Provenance provenance) throws Exception;

    /**
     * Persists bytes fetched by the trusted AI service for an allowlisted external asset.
     * The core service never accepts or fetches a caller-provided URL.
     */
    Picture createImported(MultipartFile file, String provider, String assetId, String name,
                           Long spaceId, User actor, String idempotencyKey) throws Exception;

    record GeneratedRequestStatus(String status,Long pictureId) {}
    record Provenance(String provider,String providerAssetId,String model,String providerRequestId,
                      java.util.UUID conversationId,java.util.UUID turnId,String promptSha256) {}
    GeneratedRequestStatus generatedRequestStatus(String idempotencyKey,User actor);
}
