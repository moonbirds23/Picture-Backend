package com.moonbird.picturebackend.controller;

import com.moonbird.picturebackend.annotation.AuthCheck;
import com.moonbird.picturebackend.common.BaseResponse;
import com.moonbird.picturebackend.common.ResultUtils;
import com.moonbird.picturebackend.constant.UserConstant;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import com.moonbird.picturebackend.model.dto.picture.PictureLifecycleReviewRequest;
import com.moonbird.picturebackend.model.entity.Picture;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.model.vo.PictureVO;
import com.moonbird.picturebackend.service.PictureLifecycleService;
import com.moonbird.picturebackend.service.UserService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Admin picture review endpoint. The review itself enforces the idempotency
 * key and writes the immutable history row.
 */
@RestController
@RequestMapping("/api/v1/admin/pictures")
public class AdminPictureController {

    @Resource
    private PictureLifecycleService pictureLifecycleService;

    @Resource
    private UserService userService;

    @PostMapping("/{pictureId}/review")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<PictureVO> review(@PathVariable Long pictureId,
                                          @RequestHeader(value = "X-Idempotency-Key", required = false) String idempotencyKey,
                                          @RequestBody PictureLifecycleReviewRequest reviewRequest,
                                          HttpServletRequest request) {
        ThrowUtils.throwIf(idempotencyKey == null || idempotencyKey.isBlank(),
                ErrorCode.PARAMS_ERROR, "缺少幂等键 X-Idempotency-Key");
        User loginUser = userService.getLoginUser(request);
        Picture picture = pictureLifecycleService.review(pictureId,
                reviewRequest.getDecision(), reviewRequest.getMessage(), loginUser, idempotencyKey);
        return ResultUtils.success(PictureVO.objToVo(picture));
    }
}
