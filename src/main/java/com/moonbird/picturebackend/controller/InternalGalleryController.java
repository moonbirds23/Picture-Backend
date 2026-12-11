package com.moonbird.picturebackend.controller;

import com.moonbird.picturebackend.common.*;
import com.moonbird.picturebackend.config.InternalTokenValidator;
import com.moonbird.picturebackend.exception.*;
import com.moonbird.picturebackend.manager.CosManager;
import com.moonbird.picturebackend.model.entity.*;
import com.moonbird.picturebackend.service.*;
import jakarta.servlet.http.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController @RequestMapping("/internal/v1/pictures") @RequiredArgsConstructor
public class InternalGalleryController {
    private final InternalTokenValidator token;
    private final IdentityService identities;
    private final ResourceAuthorizationService authorization;
    private final PictureService pictures;
    private final CosManager cos;
    private final JdbcTemplate jdbc;
    private final com.moonbird.picturebackend.config.ContentSafetyProperties contentSafety;
    public record Batch(List<Long> pictureIds,String operation){}
    public record Catalog(int offset,int limit,String keyword,String category,List<String> tags,Boolean favoritedOnly,String sourceType,String scope,List<Long> pictureIds){}
    public record ProfileStatus(Long sourceVersion,String profileStatus,String vectorStatus){}

    /** Explicit recall scopes of the AI gallery surfaces (launch-plan §5.2). */
    public enum CatalogScope { PERSONAL_OWNED, PERSONAL_FAVORITES, EXPLICIT_IDS }

    /**
     * Shared moderation gate: only a picture whose current resource version passed under the
     * active content-safety policy may enter any recall scope. This mirrors the machine
     * moderation requirement of {@code ResourceAuthorizationService.requirePicture(..,REFERENCE)}.
     */
    private static final String MODERATED =
            "p.deleted_at IS NULL AND p.moderation_state='PASS'"
            + " AND p.moderated_resource_version=p.resource_version AND p.moderation_policy_version=?";

    /** Personal predicate: owned by the actor and outside every team space. */
    static final String PERSONAL_OWNED = "p.space_id IS NULL AND p.owner_user_id=?";

    /** Public predicate; moderation is already enforced by {@link #MODERATED}. */
    static final String PUBLIC_APPROVED = "(p.visibility='PUBLIC' AND p.review_status='APPROVED')";

    /**
     * WHERE fragment of one recall scope. Team spaces and the public gallery are never mixed
     * into the personal default: each scope selects exactly one candidate set.
     *
     * @param explicitIdCount number of {@code ?} placeholders for {@link CatalogScope#EXPLICIT_IDS}
     */
    static String scopeWhere(CatalogScope scope,int explicitIdCount){
        return switch(scope){
            case PERSONAL_OWNED -> MODERATED+" AND "+PERSONAL_OWNED;
            case PERSONAL_FAVORITES -> MODERATED
                    +" AND EXISTS(SELECT 1 FROM core.user_picture_favorite f WHERE f.picture_id=p.id AND f.user_id=?)"
                    +" AND ("+PERSONAL_OWNED+" OR "+PUBLIC_APPROVED+")";
            case EXPLICIT_IDS -> MODERATED+" AND p.id IN ("
                    +String.join(",",Collections.nCopies(explicitIdCount,"?"))+")";
        };
    }

    /** {@code scope} wins when present; {@code favoritedOnly} stays readable for older callers. */
    static CatalogScope resolveScope(Catalog body){
        String requested=body.scope()==null?null:body.scope().trim().toUpperCase(Locale.ROOT);
        if(requested==null || requested.isEmpty()){
            requested=Boolean.TRUE.equals(body.favoritedOnly())?"PERSONAL_FAVORITES":"PERSONAL_OWNED";
        }
        try{return CatalogScope.valueOf(requested);}
        catch(IllegalArgumentException invalid){
            throw new BusinessException(ErrorCode.PARAMS_ERROR,"未知的图库 scope: "+body.scope());
        }
    }

    /** Explicit ids are validated (non-empty, bounded, positive, deduplicated) before any recall. */
    static List<Long> explicitIds(List<Long> pictureIds){
        ThrowUtils.throwIf(pictureIds==null || pictureIds.isEmpty() || pictureIds.size()>100,ErrorCode.PARAMS_ERROR);
        ThrowUtils.throwIf(pictureIds.stream().anyMatch(id->id==null || id<=0),ErrorCode.PARAMS_ERROR);
        return pictureIds.stream().distinct().toList();
    }
    private User actor(HttpServletRequest request){
        token.assertValid(request.getHeader("X-Internal-Token"));
        String bearer=request.getHeader("Authorization");
        ThrowUtils.throwIf(bearer==null || !bearer.startsWith("Bearer "),ErrorCode.NOT_LOGIN_ERROR);
        User actor=identities.requireToken(bearer.substring(7));
        ThrowUtils.throwIf(!actor.getId().toString().equals(request.getHeader("X-Actor-User-Id")),ErrorCode.FORBIDDEN_ERROR);
        return actor;
    }
    @PostMapping("/batch-authorize") public BaseResponse<?> batch(@RequestBody Batch body,HttpServletRequest request){
        User actor=actor(request);
        ThrowUtils.throwIf(body.pictureIds()==null || body.pictureIds().size()>100 || !Set.of("VIEW","REFERENCE","EDIT").contains(body.operation()==null?"":body.operation()),ErrorCode.PARAMS_ERROR);
        List<Long> distinctIds = body.pictureIds().stream().distinct().toList();
        for(Long id:distinctIds) ThrowUtils.throwIf(id==null || id<=0,ErrorCode.PARAMS_ERROR);
        List<Picture> authorized = authorization.filterAuthorizedPictures(distinctIds, actor, body.operation());
        return ResultUtils.success(batchViews(authorized, actor));
    }
    @PostMapping("/catalog") public BaseResponse<?> catalog(@RequestBody Catalog body,HttpServletRequest request){
        User actor=actor(request);
        ThrowUtils.throwIf(body.offset()<0 || body.limit()<1 || body.limit()>100,ErrorCode.PARAMS_ERROR);
        CatalogScope scope=resolveScope(body);
        List<Long> explicitIds=scope==CatalogScope.EXPLICIT_IDS?explicitIds(body.pictureIds()):List.of();
        String where=scopeWhere(scope,explicitIds.size());
        // Bind order follows the "?" order of scopeWhere: policy version, then the scope predicate.
        var args=new ArrayList<Object>();
        args.add(contentSafety.getPolicyVersion());
        if(scope!=CatalogScope.EXPLICIT_IDS)args.add(actor.getId());
        if(scope==CatalogScope.PERSONAL_FAVORITES)args.add(actor.getId());
        if(scope==CatalogScope.EXPLICIT_IDS)args.addAll(explicitIds);
        if(body.keyword()!=null && !body.keyword().isBlank()){
            String escaped = body.keyword().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            where+=" AND (p.name ILIKE ? ESCAPE '\\' OR p.introduction ILIKE ? ESCAPE '\\')";
            args.add("%"+escaped+"%");args.add("%"+escaped+"%");
        }
        if(body.category()!=null && !body.category().isBlank()){where+=" AND p.category=?";args.add(body.category());}
        if(body.sourceType()!=null && !body.sourceType().isBlank()){where+=" AND p.source_type=?";args.add(body.sourceType().toUpperCase(Locale.ROOT));}
        if(body.tags()!=null && !body.tags().isEmpty()){where+=" AND p.tags @> ?::jsonb";args.add(cn.hutool.json.JSONUtil.toJsonStr(body.tags()));}
        // Explicit ids are counted after authorization so a foreign id cannot be probed via "total".
        Long total=scope==CatalogScope.EXPLICIT_IDS?null
                :jdbc.queryForObject("SELECT COUNT(*) FROM core.picture p WHERE "+where,Long.class,args.toArray());
        args.add(body.limit());args.add(body.offset());
        var ids=jdbc.queryForList("SELECT p.id FROM core.picture p WHERE "+where+" ORDER BY p.updated_at DESC,p.id LIMIT ? OFFSET ?",Long.class,args.toArray());
        // Batched authorization + batched ai_status & favorites eliminates 3N+1 query storm.
        List<Picture> authorized = authorization.filterAuthorizedPictures(ids, actor, "REFERENCE");
        var records = batchViews(authorized, actor);
        return ResultUtils.success(Map.of("records",records,"total",total==null?records.size():total));
    }
    @GetMapping("/{pictureId}/content") public void content(@PathVariable Long pictureId,HttpServletRequest request,HttpServletResponse response) throws java.io.IOException {
        User actor=actor(request);Picture picture=authorization.requirePicture(pictureId,actor,"REFERENCE");
        var object=cos.getObject(picture.getObjectKey());
        response.setContentType(object.getObjectMetadata().getContentType());response.setHeader("Cache-Control","private, no-store");response.setHeader("X-Content-Type-Options","nosniff");
        try(var input=object.getObjectContent()){input.transferTo(response.getOutputStream());}
    }
    @PostMapping("/{pictureId}/profile-status") public BaseResponse<Boolean> profileStatus(
            @PathVariable Long pictureId,@RequestBody ProfileStatus body,HttpServletRequest request){
        User actor=actor(request);Picture picture=authorization.requirePicture(pictureId,actor,"REFERENCE");
        ThrowUtils.throwIf(body==null || body.sourceVersion()==null || body.sourceVersion()<1
                || !Set.of("READY","FAILED").contains(body.profileStatus())
                || !Set.of("PENDING","READY","FAILED").contains(body.vectorStatus()),ErrorCode.PARAMS_ERROR);
        ThrowUtils.throwIf(!Objects.equals(picture.getResourceVersion(),body.sourceVersion()),ErrorCode.CONFLICT_ERROR,
                "图片版本已变化，派生状态已过期");
        jdbc.update("""
                INSERT INTO core.picture_ai_status(picture_id,source_version,profile_status,vector_status)
                VALUES(?,?,?,?) ON CONFLICT(picture_id) DO UPDATE SET source_version=EXCLUDED.source_version,
                profile_status=EXCLUDED.profile_status,vector_status=EXCLUDED.vector_status,updated_at=now()
                """,pictureId,body.sourceVersion(),body.profileStatus(),body.vectorStatus());
        return ResultUtils.success(true);
    }
    private List<Map<String,Object>> batchViews(List<Picture> pics, User actor) {
        if (pics == null || pics.isEmpty()) return List.of();
        List<Long> ids = pics.stream().map(Picture::getId).toList();
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));

        Map<Long, Map<String, Object>> aiByPicId = new HashMap<>();
        jdbc.query("SELECT picture_id, source_version, profile_status, vector_status FROM core.picture_ai_status WHERE picture_id IN (" + placeholders + ")",
                rs -> {
                    Map<String, Object> row = new HashMap<>();
                    row.put("source_version", rs.getLong("source_version"));
                    row.put("profile_status", rs.getString("profile_status"));
                    row.put("vector_status", rs.getString("vector_status"));
                    aiByPicId.put(rs.getLong("picture_id"), row);
                }, ids.toArray());

        List<Object> favArgs = new ArrayList<>(ids.size() + 1);
        favArgs.add(actor.getId());
        favArgs.addAll(ids);
        Set<Long> favIds = new HashSet<>(jdbc.queryForList(
                "SELECT picture_id FROM core.user_picture_favorite WHERE user_id=? AND picture_id IN (" + placeholders + ")",
                Long.class, favArgs.toArray()));

        List<Map<String, Object>> result = new ArrayList<>(pics.size());
        for (Picture p : pics) {
            result.add(view(p, aiByPicId.get(p.getId()), favIds.contains(p.getId())));
        }
        return result;
    }

    private Map<String,Object> view(Picture p, Map<String,Object> aiRow, boolean favorited){
        var m=new LinkedHashMap<String,Object>();
        m.put("id",p.getId());m.put("url","/api/v1/pictures/"+p.getId()+"/content");m.put("name",p.getName());m.put("introduction",p.getIntroduction());m.put("category",p.getCategory());
        m.put("tags",p.getTags()==null?List.of():cn.hutool.json.JSONUtil.toList(p.getTags(),String.class));
        m.put("picSize",p.getPicSize());m.put("picWidth",p.getPicWidth());m.put("picHeight",p.getPicHeight());m.put("picScale",p.getPicScale());m.put("picFormat",p.getPicFormat());m.put("picColor",p.getPicColor());
        m.put("userId",p.getOwnerUserId());m.put("spaceId",p.getSpaceId());m.put("sourceType",p.getSourceType());m.put("visibility",p.getVisibility());m.put("reviewState",p.getReviewState());
        m.put("reviewStatus","APPROVED".equals(p.getReviewState())?1:"REJECTED".equals(p.getReviewState())?2:0);
        m.put("picHash",p.getPicHash());m.put("storageLocation",p.getStorageLocation());
        m.put("resourceVersion",String.valueOf(p.getResourceVersion()));
        m.put("moderationState",p.getModerationState());
        boolean versionMatched = aiRow != null && Objects.equals(p.getResourceVersion(), aiRow.get("source_version"));
        m.put("profileStatus", versionMatched ? aiRow.get("profile_status") : "NOT_ANALYZED");
        m.put("vectorStatus", versionMatched ? aiRow.get("vector_status") : "NOT_INDEXED");
        m.put("createTime",p.getCreatedAt()==null?null:p.getCreatedAt().toInstant().atOffset(java.time.ZoneOffset.UTC).toLocalDateTime());
        m.put("updateTime",p.getUpdatedAt()==null?null:p.getUpdatedAt().toInstant().atOffset(java.time.ZoneOffset.UTC).toLocalDateTime());
        m.put("favorited", favorited);
        return m;
    }
}
