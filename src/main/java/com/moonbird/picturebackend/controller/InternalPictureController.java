package com.moonbird.picturebackend.controller;

import com.moonbird.picturebackend.common.BaseResponse;
import com.moonbird.picturebackend.common.ResultUtils;
import com.moonbird.picturebackend.config.InternalTokenValidator;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import com.moonbird.picturebackend.model.entity.Picture;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.service.PictureLifecycleService;
import com.moonbird.picturebackend.service.UserService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import jakarta.annotation.Resource;

/**
 * Internal service-to-service entry used by ai-agent to persist generated
 * pictures. Not routed by the public gateway; requires the internal token,
 * a verified actor user id and an idempotency key.
 */
@RestController
@RequestMapping("/internal/v1/pictures")
public class InternalPictureController {

    @Resource
    private InternalTokenValidator internalTokenValidator;

    @Resource
    private PictureLifecycleService pictureLifecycleService;

    @Resource
    private UserService userService;

    @PostMapping("/generated")
    public BaseResponse<Long> createGenerated(
            @RequestPart("file") MultipartFile file,
            @RequestParam(value = "name", required = false) String name,
            @RequestParam(value = "spaceId", required = false) Long spaceId,
            @RequestHeader(value = "X-Internal-Token", required = false) String internalToken,
            @RequestHeader(value = "X-Actor-User-Id", required = false) String actorUserId,
            @RequestHeader(value = "X-Idempotency-Key", required = false) String idempotencyKey) throws Exception {
        internalTokenValidator.assertValid(internalToken);

        ThrowUtils.throwIf(idempotencyKey == null || idempotencyKey.isBlank(),
                ErrorCode.PARAMS_ERROR, "缺少幂等键 X-Idempotency-Key");
        ThrowUtils.throwIf(actorUserId == null || actorUserId.isBlank(),
                ErrorCode.PARAMS_ERROR, "缺少操作用户 X-Actor-User-Id");

        Long actorId;
        try {
            actorId = Long.valueOf(actorUserId);
        } catch (NumberFormatException e) {
            throw new com.moonbird.picturebackend.exception.BusinessException(
                    ErrorCode.PARAMS_ERROR, "操作用户 X-Actor-User-Id 无效");
        }

        User actor = userService.getById(actorId);
        ThrowUtils.throwIf(actor == null || !"ACTIVE".equals(actor.getStatus()),
                ErrorCode.FORBIDDEN_ERROR, "操作用户不存在或未激活");

        Picture picture = pictureLifecycleService.createGenerated(file, name, spaceId, actor, idempotencyKey);
        return ResultUtils.success(picture.getId());
    }
}
