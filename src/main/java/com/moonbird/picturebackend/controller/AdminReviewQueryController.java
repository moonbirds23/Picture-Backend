package com.moonbird.picturebackend.controller;

import com.moonbird.picturebackend.common.*;
import com.moonbird.picturebackend.exception.*;
import com.moonbird.picturebackend.service.*;
import com.moonbird.picturebackend.model.vo.PictureResourceVO;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/picture-reviews")
public class AdminReviewQueryController {
    private final IdentityService identity;
    private final JdbcTemplate jdbc;
    private final PictureService pictures;
    @GetMapping public BaseResponse<?> list(@RequestParam(defaultValue="1") int page,
            @RequestParam(defaultValue="20") int pageSize, @RequestParam(defaultValue="PENDING") String reviewStatus) {
        ThrowUtils.throwIf(!"ADMIN".equals(identity.requireCurrent().getRole()),ErrorCode.FORBIDDEN_ERROR);
        ThrowUtils.throwIf(page<1 || pageSize<1 || pageSize>100 || !Set.of("PENDING","APPROVED","REJECTED").contains(reviewStatus),ErrorCode.PARAMS_ERROR);
        var ids=jdbc.queryForList("SELECT id FROM core.picture WHERE deleted_at IS NULL AND review_status=? ORDER BY updated_at DESC,id DESC LIMIT ? OFFSET ?",Long.class,reviewStatus,pageSize,(long)(page-1)*pageSize);
        var records=ids.stream().map(id -> Map.of("picture",PictureResourceVO.of(pictures.getById(id)),
                "history",jdbc.queryForList("SELECT id,decision,message,reviewer_user_id AS \"reviewerUserId\",created_at AS \"createdAt\" FROM core.picture_review WHERE picture_id=? ORDER BY id DESC",id))).toList();
        return ResultUtils.success(Map.of("records",records,"page",page,"pageSize",pageSize,"total",
                jdbc.queryForObject("SELECT COUNT(*) FROM core.picture WHERE deleted_at IS NULL AND review_status=?",Long.class,reviewStatus)));
    }
}
