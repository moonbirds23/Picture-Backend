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
    public record Batch(List<Long> pictureIds,String operation){}
    public record Catalog(int offset,int limit,String keyword,String category,List<String> tags,Boolean favoritedOnly,String sourceType){}
    public record ProfileStatus(Long sourceVersion,String profileStatus,String vectorStatus){}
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
        List<Map<String,Object>> allowed=new ArrayList<>();
        for(Long id:body.pictureIds().stream().distinct().toList()) {
            ThrowUtils.throwIf(id==null || id<=0,ErrorCode.PARAMS_ERROR);
            try{allowed.add(view(authorization.requirePicture(id,actor,body.operation()),actor));}
            catch(BusinessException denied){if(denied.getCode()!=ErrorCode.NOT_FOUND_ERROR.getCode())throw denied;}
        }
        return ResultUtils.success(allowed);
    }
    @PostMapping("/catalog") public BaseResponse<?> catalog(@RequestBody Catalog body,HttpServletRequest request){
        User actor=actor(request);
        ThrowUtils.throwIf(body.offset()<0 || body.limit()<1 || body.limit()>100,ErrorCode.PARAMS_ERROR);
        String where="p.deleted_at IS NULL AND (p.owner_user_id=? OR (p.visibility='PUBLIC' AND p.review_status='APPROVED') OR EXISTS(SELECT 1 FROM core.space s WHERE s.id=p.space_id AND s.deleted_at IS NULL AND (s.owner_user_id=? OR EXISTS(SELECT 1 FROM core.space_user su WHERE su.space_id=s.id AND su.user_id=?))))";
        var args=new ArrayList<Object>(List.of(actor.getId(),actor.getId(),actor.getId()));
        if(body.keyword()!=null && !body.keyword().isBlank()){where+=" AND (p.name ILIKE ? OR p.introduction ILIKE ?)";args.add("%"+body.keyword()+"%");args.add("%"+body.keyword()+"%");}
        if(body.category()!=null && !body.category().isBlank()){where+=" AND p.category=?";args.add(body.category());}
        if(body.sourceType()!=null && !body.sourceType().isBlank()){where+=" AND p.source_type=?";args.add(body.sourceType().toUpperCase(Locale.ROOT));}
        if(body.tags()!=null && !body.tags().isEmpty()){where+=" AND p.tags @> ?::jsonb";args.add(cn.hutool.json.JSONUtil.toJsonStr(body.tags()));}
        if(Boolean.TRUE.equals(body.favoritedOnly())){where+=" AND EXISTS(SELECT 1 FROM core.user_picture_favorite f WHERE f.picture_id=p.id AND f.user_id=?)";args.add(actor.getId());}
        Long total=jdbc.queryForObject("SELECT COUNT(*) FROM core.picture p WHERE "+where,Long.class,args.toArray());
        args.add(body.limit());args.add(body.offset());
        var ids=jdbc.queryForList("SELECT p.id FROM core.picture p WHERE "+where+" ORDER BY p.updated_at DESC,p.id LIMIT ? OFFSET ?",Long.class,args.toArray());
        var records=new ArrayList<Map<String,Object>>();
        for(Long id:ids)try{records.add(view(authorization.requirePicture(id,actor,"VIEW"),actor));}catch(BusinessException denied){if(denied.getCode()!=40400)throw denied;}
        return ResultUtils.success(Map.of("records",records,"total",total));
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
    private Map<String,Object> view(Picture p,User actor){
        var m=new LinkedHashMap<String,Object>();
        m.put("id",p.getId());m.put("url","/api/v1/pictures/"+p.getId()+"/content");m.put("name",p.getName());m.put("introduction",p.getIntroduction());m.put("category",p.getCategory());
        m.put("tags",p.getTags()==null?List.of():cn.hutool.json.JSONUtil.toList(p.getTags(),String.class));
        m.put("picSize",p.getPicSize());m.put("picWidth",p.getPicWidth());m.put("picHeight",p.getPicHeight());m.put("picScale",p.getPicScale());m.put("picFormat",p.getPicFormat());m.put("picColor",p.getPicColor());
        m.put("userId",p.getOwnerUserId());m.put("spaceId",p.getSpaceId());m.put("sourceType",p.getSourceType());m.put("visibility",p.getVisibility());m.put("reviewState",p.getReviewState());
        m.put("reviewStatus","APPROVED".equals(p.getReviewState())?1:"REJECTED".equals(p.getReviewState())?2:0);
        m.put("picHash",p.getPicHash());m.put("storageLocation",p.getStorageLocation());
        m.put("resourceVersion",String.valueOf(p.getResourceVersion()));
        var ai=jdbc.queryForList("SELECT profile_status,vector_status FROM core.picture_ai_status WHERE picture_id=? AND source_version=?",p.getId(),p.getResourceVersion());
        m.put("profileStatus",ai.isEmpty()?"NOT_ANALYZED":ai.getFirst().get("profile_status"));
        m.put("vectorStatus",ai.isEmpty()?"NOT_INDEXED":ai.getFirst().get("vector_status"));
        m.put("createTime",p.getCreatedAt()==null?null:p.getCreatedAt().toInstant().atOffset(java.time.ZoneOffset.UTC).toLocalDateTime());
        m.put("updateTime",p.getUpdatedAt()==null?null:p.getUpdatedAt().toInstant().atOffset(java.time.ZoneOffset.UTC).toLocalDateTime());
        m.put("favorited",jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM core.user_picture_favorite WHERE user_id=? AND picture_id=?)",Boolean.class,actor.getId(),p.getId()));
        return m;
    }
}
