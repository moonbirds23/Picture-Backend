package com.moonbird.picturebackend.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.moonbird.picturebackend.common.BaseResponse;
import com.moonbird.picturebackend.common.ResultUtils;
import com.moonbird.picturebackend.exception.ThrowUtils;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.model.entity.Picture;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.model.vo.PictureVO;
import com.moonbird.picturebackend.service.PictureLifecycleService;
import com.moonbird.picturebackend.service.UserService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;

/**
 * External picture lifecycle endpoints under the Stage C contract.
 */
@RestController
@RequestMapping("/api/v1/pictures")
public class PictureLifecycleController {

    @Resource
    private PictureLifecycleService pictureLifecycleService;

    @Resource
    private UserService userService;

    @PostMapping("/{pictureId}/publish")
    public BaseResponse<PictureVO> publish(@PathVariable Long pictureId, HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        Picture picture = pictureLifecycleService.publish(pictureId, loginUser);
        return ResultUtils.success(PictureVO.objToVo(picture));
    }

    @PutMapping("/{pictureId}/favorite")
    public BaseResponse<Boolean> favorite(@PathVariable Long pictureId, HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        pictureLifecycleService.favorite(pictureId, loginUser);
        return ResultUtils.success(true);
    }

    @DeleteMapping("/{pictureId}/favorite")
    public BaseResponse<Boolean> unfavorite(@PathVariable Long pictureId, HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        pictureLifecycleService.unfavorite(pictureId, loginUser);
        return ResultUtils.success(true);
    }

    @GetMapping("/public")
    public BaseResponse<?> publicPictures(@RequestParam(defaultValue = "1") long page,
                                          @RequestParam(defaultValue = "20") long pageSize,
                                          @RequestParam(required = false) String category,
                                          @RequestParam(required = false) java.util.List<String> tags,
                                          @RequestParam(required = false) String keyword,
                                          @RequestParam(required = false) java.time.Instant cursorCreatedAt,
                                          @RequestParam(required = false) Long cursorId) {
        ThrowUtils.throwIf(page < 1 || pageSize < 1 || pageSize > 100, ErrorCode.PARAMS_ERROR);
        ThrowUtils.throwIf((cursorCreatedAt == null) != (cursorId == null), ErrorCode.PARAMS_ERROR,
                "游标参数 cursorCreatedAt 与 cursorId 必须成对传入");
        var query = new PictureLifecycleService.PublicGalleryQuery(
                page, pageSize, category, tags, keyword, cursorCreatedAt, cursorId);
        var result = pictureLifecycleService.queryPublicPictures(query);
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("records", result.records());
        body.put("page", result.page());
        body.put("pageSize", result.pageSize());
        body.put("total", result.total());
        if (result.nextCursorCreatedAt() != null && result.nextCursorId() != null) {
            body.put("nextCursorCreatedAt", result.nextCursorCreatedAt().toString());
            body.put("nextCursorId", result.nextCursorId());
        }
        body.put("hasMore", result.hasMore());
        return ResultUtils.success(body);
    }
}
