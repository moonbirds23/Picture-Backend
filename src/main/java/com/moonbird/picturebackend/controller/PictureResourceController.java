package com.moonbird.picturebackend.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.moonbird.picturebackend.common.*;
import com.moonbird.picturebackend.exception.*;
import com.moonbird.picturebackend.manager.CosManager;
import com.moonbird.picturebackend.model.entity.*;
import com.moonbird.picturebackend.model.dto.picture.PictureUploadRequest;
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
    public record Edit(String name, String introduction, String category, List<String> tags) {}

    private User optionalUser() {
        return StpUtil.getTokenValue() == null ? null : identity.requireCurrent();
    }
    private com.moonbird.picturebackend.model.vo.PictureResourceVO view(Long id) {
        Picture picture=pictures.getById(id);
        ThrowUtils.throwIf(picture==null,ErrorCode.NOT_FOUND_ERROR);
        return com.moonbird.picturebackend.model.vo.PictureResourceVO.of(picture);
    }

    @PostMapping(consumes="multipart/form-data")
    public BaseResponse<?> upload(@RequestPart("file") MultipartFile file,
            @RequestParam(required=false) String name, @RequestParam(required=false) Long spaceId,
            @RequestParam(required=false) String introduction, @RequestParam(required=false) String category,
            @RequestParam(required=false) List<String> tags) {
        User actor = identity.requireCurrent();
        if (spaceId != null) authorization.requireSpace(spaceId, actor, "EDIT");
        PictureUploadRequest input = new PictureUploadRequest();
        input.setPicName(name);
        input.setSpaceId(spaceId);
        Long id=pictures.uploadPicture(file,input,actor).getId();
        if(introduction!=null || category!=null || tags!=null) edit(id,new Edit(null,introduction,category,tags));
        return ResultUtils.success(view(id));
    }

    @GetMapping("/{pictureId}")
    public BaseResponse<?> get(@PathVariable Long pictureId) {
        authorization.requirePicture(pictureId,optionalUser(),"VIEW");
        return ResultUtils.success(view(pictureId));
    }

    @GetMapping("/{pictureId}/content")
    public void content(@PathVariable Long pictureId, HttpServletResponse response) throws java.io.IOException {
        Picture picture = authorization.requirePicture(pictureId,optionalUser(),"VIEW");
        var object = cos.getObject(picture.getObjectKey());
        response.setHeader("Cache-Control","private, no-store");
        response.setHeader("X-Content-Type-Options","nosniff");
        response.setContentType(object.getObjectMetadata().getContentType());
        try (var input = object.getObjectContent()) { input.transferTo(response.getOutputStream()); }
    }

    @GetMapping
    public BaseResponse<?> list(@RequestParam(defaultValue="1") int page,
            @RequestParam(defaultValue="20") int pageSize, @RequestParam(required=false) Long spaceId,
            @RequestParam(required=false) String keyword, @RequestParam(required=false) String category,
            @RequestParam(required=false) List<String> tags, @RequestParam(required=false) String sourceType,
            @RequestParam(defaultValue="false") boolean favoritedOnly) {
        User actor = identity.requireCurrent();
        ThrowUtils.throwIf(page < 1 || pageSize < 1 || pageSize > 100,ErrorCode.PARAMS_ERROR);
        if (spaceId != null) authorization.requireSpace(spaceId,actor,"VIEW");
        String scope = "p.deleted_at IS NULL AND (p.owner_user_id=? OR EXISTS(SELECT 1 FROM core.space s WHERE s.id=p.space_id AND s.deleted_at IS NULL AND (s.owner_user_id=? OR EXISTS(SELECT 1 FROM core.space_user su WHERE su.space_id=s.id AND su.user_id=?))))";
        List<Object> args = new ArrayList<>(List.of(actor.getId(),actor.getId(),actor.getId()));
        if (favoritedOnly) scope="("+scope+" OR (p.deleted_at IS NULL AND p.visibility='PUBLIC' AND p.review_status='APPROVED'))";
        if (spaceId != null) { scope += " AND p.space_id=?"; args.add(spaceId); }
        if (keyword!=null && !keyword.isBlank()) { scope+=" AND (p.name ILIKE ? OR p.introduction ILIKE ?)"; args.add("%"+keyword+"%");args.add("%"+keyword+"%"); }
        if (category!=null && !category.isBlank()) { scope+=" AND p.category=?";args.add(category); }
        if (sourceType!=null && !sourceType.isBlank()) { scope+=" AND p.source_type=?";args.add(sourceType); }
        if (tags!=null && !tags.isEmpty()) { scope+=" AND p.tags @> ?::jsonb";args.add(cn.hutool.json.JSONUtil.toJsonStr(tags)); }
        if (favoritedOnly) { scope+=" AND EXISTS(SELECT 1 FROM core.user_picture_favorite f WHERE f.picture_id=p.id AND f.user_id=?)";args.add(actor.getId()); }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM core.picture p WHERE "+scope,Long.class,args.toArray());
        args.add(pageSize); args.add((long)(page-1)*pageSize);
        var ids = jdbc.queryForList("SELECT p.id FROM core.picture p WHERE "+scope+" ORDER BY p.created_at DESC,p.id DESC LIMIT ? OFFSET ?",Long.class,args.toArray());
        return ResultUtils.success(Map.of("records",ids.stream().map(this::view).toList(),"page",page,"pageSize",pageSize,"total",total));
    }

    @PatchMapping("/{pictureId}")
    public BaseResponse<?> edit(@PathVariable Long pictureId,@RequestBody Edit input) {
        User actor=identity.requireCurrent();
        ThrowUtils.throwIf(input.name()!=null && (input.name().isBlank() || input.name().length()>255),ErrorCode.PARAMS_ERROR);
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
        });
        return ResultUtils.success(view(pictureId));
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
