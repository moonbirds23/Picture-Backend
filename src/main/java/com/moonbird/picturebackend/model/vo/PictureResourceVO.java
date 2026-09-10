package com.moonbird.picturebackend.model.vo;

import com.moonbird.picturebackend.model.entity.Picture;
import java.util.List;

/**
 * Shared picture resource contract exposed to external clients.
 *
 * <p>{@code url} and {@code thumbnailUrl} are derived, actor-independent content endpoints.
 * {@code favorited} and {@code reviewMessage} are actor-dependent: the single-argument
 * {@link #of(Picture)} keeps legacy/admin callers working with safe defaults
 * ({@code favorited=false}, {@code reviewMessage=null}), while callers that know the acting
 * user use the actor-aware overload {@link #of(Picture, Long, boolean, String)}.</p>
 */
public record PictureResourceVO(Long id, String name, String introduction, String category, List<String> tags,
        Long picSize, Integer picWidth, Integer picHeight, String picFormat, Long ownerUserId, Long spaceId,
        String sourceType, String visibility, String reviewStatus, String moderationState, String url, Boolean favorited,
        String thumbnailUrl, String reviewMessage) {

    public static PictureResourceVO of(Picture p) {
        return of(p, null, false, null);
    }

    public static PictureResourceVO of(Picture p, Long actorUserId, boolean favorited, String reviewMessage) {
        return new PictureResourceVO(p.getId(), p.getName(), p.getIntroduction(), p.getCategory(),
                p.getTags() == null ? List.of() : cn.hutool.json.JSONUtil.toList(p.getTags(), String.class),
                p.getPicSize(), p.getPicWidth(), p.getPicHeight(), p.getPicFormat(), p.getOwnerUserId(),
                p.getSpaceId(), p.getSourceType(), p.getVisibility(), p.getReviewState(), p.getModerationState(),
                "PASS".equals(p.getModerationState()) ? "/api/v1/pictures/" + p.getId() + "/content" : null,
                favorited,
                "PASS".equals(p.getModerationState()) ? "/api/v1/pictures/" + p.getId() + "/thumbnail" : null,
                reviewMessage);
    }
}
