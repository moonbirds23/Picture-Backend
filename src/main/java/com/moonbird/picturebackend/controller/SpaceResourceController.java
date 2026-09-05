package com.moonbird.picturebackend.controller;

import com.moonbird.picturebackend.common.*;
import com.moonbird.picturebackend.exception.*;
import com.moonbird.picturebackend.model.dto.space.SpaceAddRequest;
import com.moonbird.picturebackend.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/v1/spaces")
@RequiredArgsConstructor
public class SpaceResourceController {
    private final IdentityService identity;
    private final ResourceAuthorizationService authorization;
    private final SpaceService spaces;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    public record Create(String name,String spaceType) {}
    public record Edit(String name) {}
    public record Member(Long userId,String spaceRole) {}
    public record Role(String spaceRole) {}
    private Map<String,Object> view(Long id) {
        return jdbc.queryForMap("SELECT id,owner_user_id AS \"ownerUserId\",name,space_type AS \"spaceType\",max_size_bytes AS \"maxSizeBytes\",max_picture_count AS \"maxPictureCount\",total_size_bytes AS \"totalSizeBytes\",total_picture_count AS \"totalPictureCount\" FROM core.space WHERE id=? AND deleted_at IS NULL",id);
    }
    @PostMapping public BaseResponse<?> create(@RequestBody Create body) {
        ThrowUtils.throwIf(body.name()==null || body.name().isBlank() || body.name().length()>20,ErrorCode.PARAMS_ERROR);
        String type=body.spaceType()==null ? "PERSONAL" : body.spaceType();
        ThrowUtils.throwIf(!Set.of("PERSONAL","TEAM").contains(type),ErrorCode.PARAMS_ERROR);
        var input=new SpaceAddRequest();input.setSpaceName(body.name());input.setSpaceType("TEAM".equals(type)?1:0);
        return ResultUtils.success(view(spaces.addSpace(input,identity.requireCurrent())));
    }
    @GetMapping public BaseResponse<?> list() {
        var actor=identity.requireCurrent();
        var ids=jdbc.queryForList("SELECT s.id FROM core.space s WHERE s.deleted_at IS NULL AND (s.owner_user_id=? OR EXISTS(SELECT 1 FROM core.space_user su WHERE su.space_id=s.id AND su.user_id=?)) ORDER BY s.id",Long.class,actor.getId(),actor.getId());
        return ResultUtils.success(ids.stream().map(this::view).toList());
    }
    @GetMapping("/{spaceId}") public BaseResponse<?> get(@PathVariable Long spaceId) {
        authorization.requireSpace(spaceId,identity.requireCurrent(),"VIEW");
        return ResultUtils.success(view(spaceId));
    }
    @PatchMapping("/{spaceId}") public BaseResponse<Boolean> edit(@PathVariable Long spaceId,@RequestBody Edit body) {
        var actor=identity.requireCurrent();
        ThrowUtils.throwIf(body.name()==null || body.name().isBlank() || body.name().length()>128,ErrorCode.PARAMS_ERROR);
        transactions.executeWithoutResult(tx -> {
            jdbc.queryForList("SELECT id FROM core.space WHERE id=? FOR UPDATE",spaceId);
            authorization.requireSpace(spaceId,actor,"MANAGE");
            jdbc.update("UPDATE core.space SET name=?,updated_at=CURRENT_TIMESTAMP WHERE id=?",body.name(),spaceId);
        });
        return ResultUtils.success(true);
    }
    @GetMapping("/{spaceId}/members") public BaseResponse<?> members(@PathVariable Long spaceId) {
        authorization.requireSpace(spaceId,identity.requireCurrent(),"VIEW");
        return ResultUtils.success(jdbc.queryForList("SELECT user_id AS \"userId\",UPPER(space_role) AS \"spaceRole\" FROM core.space_user WHERE space_id=? ORDER BY user_id",spaceId));
    }
    @PostMapping("/{spaceId}/members") public BaseResponse<Boolean> add(@PathVariable Long spaceId,@RequestBody Member member) {
        return change(spaceId,member.userId(),member.spaceRole(),false,true);
    }
    @PatchMapping("/{spaceId}/members/{userId}") public BaseResponse<Boolean> role(@PathVariable Long spaceId,@PathVariable Long userId,@RequestBody Role role) {
        return change(spaceId,userId,role.spaceRole(),false,false);
    }
    @DeleteMapping("/{spaceId}/members/{userId}") public BaseResponse<Boolean> remove(@PathVariable Long spaceId,@PathVariable Long userId) {
        return change(spaceId,userId,null,true,false);
    }
    private BaseResponse<Boolean> change(Long spaceId,Long target,String role,boolean delete,boolean add) {
        var actor=identity.requireCurrent();
        ThrowUtils.throwIf(target==null || (!delete && (role==null || !Set.of("VIEWER","EDITOR","ADMIN").contains(role))),ErrorCode.PARAMS_ERROR);
        transactions.executeWithoutResult(tx -> {
            jdbc.queryForList("SELECT id FROM core.space WHERE id=? FOR UPDATE",spaceId);
            authorization.requireSpace(spaceId,actor,"MANAGE");
            var space=view(spaceId);
            ThrowUtils.throwIf(!"TEAM".equals(space.get("spaceType")),ErrorCode.PARAMS_ERROR,"个人空间不支持成员管理");
            ThrowUtils.throwIf(String.valueOf(target).equals(String.valueOf(space.get("ownerUserId"))),ErrorCode.FORBIDDEN_ERROR,"不能修改空间所有者成员关系");
            if (!delete) {
                Long active=jdbc.queryForObject("SELECT COUNT(*) FROM core.app_user WHERE id=? AND status='ACTIVE' AND deleted_at IS NULL",Long.class,target);
                ThrowUtils.throwIf(active==null || active==0,ErrorCode.NOT_FOUND_ERROR);
            }
            if(delete) jdbc.update("DELETE FROM core.space_user WHERE space_id=? AND user_id=?",spaceId,target);
            else if(add) {
                int inserted=jdbc.update("INSERT INTO core.space_user(space_id,user_id,space_role) VALUES(?,?,?) ON CONFLICT(space_id,user_id) DO NOTHING",spaceId,target,role);
                ThrowUtils.throwIf(inserted!=1,ErrorCode.CONFLICT_ERROR);
            } else {
                int changed=jdbc.update("UPDATE core.space_user SET space_role=?,updated_at=CURRENT_TIMESTAMP WHERE space_id=? AND user_id=?",role,spaceId,target);
                ThrowUtils.throwIf(changed!=1,ErrorCode.NOT_FOUND_ERROR);
            }
        });
        return ResultUtils.success(true);
    }
}

