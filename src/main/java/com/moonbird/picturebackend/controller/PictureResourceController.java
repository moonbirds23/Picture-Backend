package com.moonbird.picturebackend.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.moonbird.picturebackend.common.*;
import com.moonbird.picturebackend.exception.*;
import com.moonbird.picturebackend.manager.CosManager;
import com.moonbird.picturebackend.model.entity.*;
import com.moonbird.picturebackend.model.dto.picture.PictureUploadRequest;
import com.moonbird.picturebackend.model.dto.picture.PictureUploadResult;
import com.moonbird.picturebackend.model.vo.PictureResourceVO;
import com.moonbird.picturebackend.service.*;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.util.*;

@RestController
@RequestMapping("/api/v1/pictures")
@RequiredArgsConstructor
public class PictureResourceController {
    private final IdentityService identity;
    private final ResourceAuthorizationService authorization;
    private final PictureService pictures;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final CosManager cos;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.moonbird.picturebackend.mq.PictureOutboxService outbox;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.moonbird.picturebackend.cache.PublicPictureCacheManager publicCache;
    public record Edit(String name, String introduction, String category, List<String> tags) {}

    /** WHERE fragment plus its bind arguments, built per recall scope. */
    public record Scope(String where, List<Object> args) {}

    /**
     * Anonymous-readable clause: only a PUBLIC picture whose review decision is APPROVED and
     * whose machine moderation snapshot still matches the current resource version.
     */
    static final String PUBLIC_READABLE =
            "(p.visibility='PUBLIC' AND p.review_status='APPROVED'"
            + " AND p.moderation_state='PASS' AND p.moderated_resource_version=p.resource_version)";

    /**
     * Candidate scope of the external gallery list (launch-plan §5.2).
     *
     * <p>Default = personal scope only: owned by the actor, outside every team space
     * ({@code space_id IS NULL}) and not soft deleted. Team spaces are deferred to a dedicated
     * resource path, and neither the public gallery nor the favorites relation is mixed into
     * this default recall.
     *
     * <p>{@code favoritedOnly=true} switches to the independent favorites view: the actor's own
     * favorite rows over either their personal pictures or public approved pictures.
     *
     * <p>The returned fragment is only a recall range; every row is re-authorized through
     * {@link ResourceAuthorizationService#requirePicture} before it is rendered.
     */
    public static Scope galleryScope(boolean favoritedOnly, Long userId) {
        if (!favoritedOnly) {
            return new Scope("p.deleted_at IS NULL AND p.space_id IS NULL AND p.owner_user_id=?",
                    List.of(userId));
        }
        return new Scope("p.deleted_at IS NULL"
                + " AND EXISTS(SELECT 1 FROM core.user_picture_favorite f WHERE f.picture_id=p.id AND f.user_id=?)"
                + " AND ((p.space_id IS NULL AND p.owner_user_id=?) OR " + PUBLIC_READABLE + ")",
                List.of(userId, userId));
    }

    private User optionalUser() {
        return StpUtil.getTokenValue() == null ? null : identity.requireCurrent();
    }

    /** Single-picture detail view: one favorite probe + (owner/admin-only) latest review message. */
    private PictureResourceVO view(Long id, User actor) {
        Picture picture = pictures.getById(id);
        ThrowUtils.throwIf(picture == null, ErrorCode.NOT_FOUND_ERROR);
        boolean favorited = actor != null && !favoritedPictureIds(actor.getId(), List.of(id)).isEmpty();
        return PictureResourceVO.of(picture, actor == null ? null : actor.getId(), favorited,
                reviewMessageFor(picture, actor));
    }

    /** One batched favorite probe for a set of picture ids; anonymous returns the empty set. */
    private Set<Long> favoritedPictureIds(Long userId, List<Long> pictureIds) {
        if (userId == null || pictureIds == null || pictureIds.isEmpty()) {
            return Collections.emptySet();
        }
        String placeholders = String.join(",", Collections.nCopies(pictureIds.size(), "?"));
        List<Object> args = new ArrayList<>(pictureIds.size() + 1);
        args.add(userId);
        args.addAll(pictureIds);
        return new HashSet<>(jdbc.queryForList("SELECT picture_id FROM core.user_picture_favorite"
                + " WHERE user_id=? AND picture_id IN (" + placeholders + ")", Long.class, args.toArray()));
    }

    /** Latest review message is only disclosed to the owner or a platform admin; never enumerable. */
    private String reviewMessageFor(Picture picture, User actor) {
        if (actor == null) return null;
        boolean owner = actor.getId().equals(picture.getOwnerUserId());
        boolean admin = "ADMIN".equals(actor.getRole());
        if (!owner && !admin) return null;
        var rows = jdbc.queryForList("SELECT message FROM core.picture_review WHERE picture_id=?"
                + " ORDER BY id DESC LIMIT 1", picture.getId());
        return rows.isEmpty() || rows.getFirst().get("message") == null
                ? null : rows.getFirst().get("message").toString();
    }

    /**
     * Single-file upload. The response body is {@code {picture, disposition}} so the client can tell
     * a new record apart from a same-owner hash dedupe hit (invite-alpha plan §3.1).
     *
     * <p>The dedupe verdict is read straight off {@code UploadOutcome.created()}; it is never
     * re-derived by querying for duplicates again. {@code view()} below only projects the shared
     * resource VO (actor-dependent favorite/review fields) and does not take part in that decision.</p>
     */
    @PostMapping(consumes="multipart/form-data")
    public BaseResponse<PictureUploadResult> upload(@RequestPart("file") MultipartFile file,
            @RequestParam(required=false) String name, @RequestParam(required=false) Long spaceId,
            @RequestParam(required=false) String introduction, @RequestParam(required=false) String category,
            @RequestParam(required=false) List<String> tags) {
        User actor = identity.requireCurrent();
        if (spaceId != null) authorization.requireSpace(spaceId, actor, "EDIT");
        PictureUploadRequest input = new PictureUploadRequest();
        input.setPicName(name);
        input.setSpaceId(spaceId);
        input.setIntroduction(introduction);
        input.setCategory(category);
        input.setTags(tags);
        PictureService.UploadOutcome outcome = pictures.uploadPictureOutcome(file, input, actor);
        Long id = outcome.picture().getId();
        return ResultUtils.success(PictureUploadResult.of(view(id, actor), outcome.created()));
    }

    @GetMapping("/{pictureId}")
    public BaseResponse<?> get(@PathVariable Long pictureId) {
        User actor = optionalUser();
        authorization.requirePicture(pictureId, actor, "VIEW");
        return ResultUtils.success(view(pictureId, actor));
    }

    @GetMapping("/{pictureId}/content")
    public void content(@PathVariable Long pictureId, HttpServletResponse response) throws java.io.IOException {
        Picture picture = authorization.requirePicture(pictureId,optionalUser(),"CONTENT");
        var object = cos.getObject(picture.getObjectKey());
        response.setHeader("Cache-Control","private, no-store");
        response.setHeader("X-Content-Type-Options","nosniff");
        response.setContentType(object.getObjectMetadata().getContentType());
        try (var input = object.getObjectContent()) { input.transferTo(response.getOutputStream()); }
    }

    @GetMapping("/{pictureId}/thumbnail")
    public void thumbnail(@PathVariable Long pictureId, HttpServletResponse response) throws java.io.IOException {
        Picture picture = authorization.requirePicture(pictureId, optionalUser(), "CONTENT");
        String key = picture.getThumbnailObjectKey();
        if (key == null || key.isBlank()) key = picture.getObjectKey();
        var object = cos.getObject(key);
        response.setHeader("Cache-Control","private, no-store");
        response.setHeader("X-Content-Type-Options","nosniff");
        response.setContentType(object.getObjectMetadata().getContentType());
        try (var input = object.getObjectContent()) { input.transferTo(response.getOutputStream()); }
    }

    @GetMapping
    public BaseResponse<?> list(@RequestParam(defaultValue="1") int page,
            @RequestParam(defaultValue="20") int pageSize,
            @RequestParam(required=false) String keyword, @RequestParam(required=false) String category,
            @RequestParam(required=false) List<String> tags, @RequestParam(required=false) String sourceType,
            @RequestParam(defaultValue="false") boolean favoritedOnly) {
        User actor = identity.requireCurrent();
        ThrowUtils.throwIf(page < 1 || pageSize < 1 || pageSize > 100,ErrorCode.PARAMS_ERROR);
        Scope recall = galleryScope(favoritedOnly, actor.getId());
        String where = recall.where();
        List<Object> args = new ArrayList<>(recall.args());
        if (keyword!=null && !keyword.isBlank()) {
            String escaped = keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            where+=" AND (p.name ILIKE ? ESCAPE '\\' OR p.introduction ILIKE ? ESCAPE '\\')";
            args.add("%"+escaped+"%");args.add("%"+escaped+"%");
        }
        if (category!=null && !category.isBlank()) { where+=" AND p.category=?";args.add(category); }
        if (sourceType!=null && !sourceType.isBlank()) { where+=" AND p.source_type=?";args.add(sourceType); }
        if (tags!=null && !tags.isEmpty()) { where+=" AND p.tags @> ?::jsonb";args.add(cn.hutool.json.JSONUtil.toJsonStr(tags)); }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM core.picture p WHERE "+where,Long.class,args.toArray());
        args.add(pageSize); args.add((long)(page-1)*pageSize);
        var ids = jdbc.queryForList("SELECT p.id FROM core.picture p WHERE "+where+" ORDER BY p.created_at DESC,p.id DESC LIMIT ? OFFSET ?",Long.class,args.toArray());
        Set<Long> favorited = favoritedPictureIds(actor.getId(), ids);
        // Batched authorization eliminates N+1 queries while preserving identical per-row gating.
        List<Picture> authorizedPictures = authorization.filterAuthorizedPictures(ids, actor, "VIEW");
        var records = new ArrayList<PictureResourceVO>(authorizedPictures.size());
        for (Picture picture : authorizedPictures) {
            records.add(PictureResourceVO.of(picture, actor.getId(), favorited.contains(picture.getId()), null));
        }
        return ResultUtils.success(Map.of("records",records,"page",page,"pageSize",pageSize,"total",total));
    }

    @PatchMapping("/{pictureId}")
    public BaseResponse<?> edit(@PathVariable Long pictureId,@RequestBody Edit input) {
        User actor=identity.requireCurrent();
        ThrowUtils.throwIf(input.name()!=null && (input.name().isBlank() || input.name().length()>128),ErrorCode.PARAMS_ERROR);
        transactions.executeWithoutResult(tx -> {
            jdbc.queryForList("SELECT id FROM core.picture WHERE id=? FOR UPDATE",pictureId);
            Picture p=authorization.requirePicture(pictureId,actor,"EDIT");
            boolean changed = (input.name()!=null && !Objects.equals(input.name(),p.getName()))
                    || (input.introduction()!=null && !Objects.equals(input.introduction(),p.getIntroduction()))
                    || (input.category()!=null && !Objects.equals(input.category(),p.getCategory()))
                    || (input.tags()!=null && !input.tags().equals(p.getTags()==null ? List.of()
                        : cn.hutool.json.JSONUtil.toList(p.getTags(),String.class)));
            if (!changed) return;
            Picture update=new Picture(); update.setId(pictureId);
            update.setName(input.name()); update.setIntroduction(input.introduction()); update.setCategory(input.category());
            if (input.tags()!=null) update.setTags(cn.hutool.json.JSONUtil.toJsonStr(input.tags()));
            if ("APPROVED".equals(p.getReviewState())) {
                update.setReviewState("PENDING"); update.setReviewStatus(0);
            }
            ThrowUtils.throwIf(!pictures.updateById(update),ErrorCode.OPERATION_ERROR);
            if (outbox != null) {
                Picture updated = pictures.getById(pictureId);
                outbox.recordEvent(com.moonbird.picturebackend.mq.PictureEventConstants.ROUTING_UPDATED, updated, List.of());
            }
            if (publicCache != null) {
                publicCache.evictPictureDetailAfterCommit(pictureId);
                if ("PUBLIC".equals(p.getVisibility())) {
                    publicCache.evictPublicGalleryAfterCommit();
                }
            }
        });
        return ResultUtils.success(view(pictureId, actor));
    }

    @DeleteMapping("/{pictureId}")
    public BaseResponse<Boolean> delete(@PathVariable Long pictureId) {
        User actor=identity.requireCurrent();
        transactions.executeWithoutResult(tx -> {
            jdbc.queryForList("SELECT id FROM core.picture WHERE id=? FOR UPDATE",pictureId);
            authorization.requirePicture(pictureId,actor,"DELETE");
            pictures.deletePicture(pictureId,actor);
        });
        return ResultUtils.success(true);
    }
}
