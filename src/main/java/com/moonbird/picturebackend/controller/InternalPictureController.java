package com.moonbird.picturebackend.controller;

import com.moonbird.picturebackend.common.BaseResponse;
import com.moonbird.picturebackend.common.ResultUtils;
import com.moonbird.picturebackend.config.InternalTokenValidator;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import com.moonbird.picturebackend.model.entity.Picture;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.service.PictureLifecycleService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import jakarta.servlet.http.HttpServletRequest;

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
    private com.moonbird.picturebackend.service.IdentityService identityService;

    @PostMapping("/generated")
    public BaseResponse<Long> createGenerated(
            @RequestPart("file") MultipartFile file,
            @RequestParam(value = "name", required = false) String name,
            @RequestParam(value = "spaceId", required = false) Long spaceId,
            @RequestParam(value = "provider", required = false) String provider,
            @RequestParam(value = "providerAssetId", required = false) String providerAssetId,
            @RequestParam(value = "model", required = false) String model,
            @RequestParam(value = "providerRequestId", required = false) String providerRequestId,
            @RequestParam(value = "conversationId", required = false) java.util.UUID conversationId,
            @RequestParam(value = "turnId", required = false) java.util.UUID turnId,
            @RequestParam(value = "promptSha256", required = false) String promptSha256,
            @RequestHeader(value = "X-Internal-Token", required = false) String internalToken,
            @RequestHeader(value = "X-Actor-User-Id", required = false) String actorUserId,
            @RequestHeader(value = "X-Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest httpRequest) throws Exception {
        internalTokenValidator.assertValid(internalToken);

        ThrowUtils.throwIf(idempotencyKey == null || idempotencyKey.isBlank(),
                ErrorCode.PARAMS_ERROR, "缺少幂等键 X-Idempotency-Key");
        ThrowUtils.throwIf(actorUserId == null || actorUserId.isBlank(),
                ErrorCode.PARAMS_ERROR, "缺少操作用户 X-Actor-User-Id");

        String authorization=httpRequest.getHeader("Authorization");
        ThrowUtils.throwIf(authorization==null || !authorization.startsWith("Bearer "),ErrorCode.NOT_LOGIN_ERROR);
        User actor=identityService.requireToken(authorization.substring(7));
        ThrowUtils.throwIf(!actor.getId().toString().equals(actorUserId),ErrorCode.FORBIDDEN_ERROR,
                "操作用户与登录身份不一致");

        Picture picture = pictureLifecycleService.createGenerated(file, name, spaceId, actor, idempotencyKey,
                new PictureLifecycleService.Provenance(provider, providerAssetId, model, providerRequestId,
                        conversationId, turnId, promptSha256));
        return ResultUtils.success(picture.getId());
    }

    /**
     * Imports bytes resolved by ai-agent from an allowlisted provider asset id.
     * Deliberately has no URL parameter: arbitrary remote fetching remains closed.
     */
    @PostMapping("/imported")
    public BaseResponse<Long> createImported(
            @RequestPart("file") MultipartFile file,
            @RequestParam("provider") String provider,
            @RequestParam("assetId") String assetId,
            @RequestParam(value = "name", required = false) String name,
            @RequestParam(value = "spaceId", required = false) Long spaceId,
            @RequestHeader(value = "X-Internal-Token", required = false) String internalToken,
            @RequestHeader(value = "X-Actor-User-Id", required = false) String actorUserId,
            @RequestHeader(value = "X-Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest httpRequest) throws Exception {
        internalTokenValidator.assertValid(internalToken);
        ThrowUtils.throwIf(idempotencyKey == null || idempotencyKey.isBlank(),
                ErrorCode.PARAMS_ERROR, "缺少幂等键 X-Idempotency-Key");
        ThrowUtils.throwIf(actorUserId == null || actorUserId.isBlank(),
                ErrorCode.PARAMS_ERROR, "缺少操作用户 X-Actor-User-Id");
        String authorization = httpRequest.getHeader("Authorization");
        ThrowUtils.throwIf(authorization == null || !authorization.startsWith("Bearer "),
                ErrorCode.NOT_LOGIN_ERROR);
        User actor = identityService.requireToken(authorization.substring(7));
        ThrowUtils.throwIf(!actor.getId().toString().equals(actorUserId), ErrorCode.FORBIDDEN_ERROR,
                "操作用户与登录身份不一致");

        Picture picture = pictureLifecycleService.createImported(
                file, provider, assetId, name, spaceId, actor, idempotencyKey);
        return ResultUtils.success(picture.getId());
    }

    @GetMapping("/generated/status")
    public BaseResponse<PictureLifecycleService.GeneratedRequestStatus> generatedStatus(
            @RequestHeader(value="X-Internal-Token",required=false)String internalToken,
            @RequestHeader(value="X-Actor-User-Id",required=false)String actorUserId,
            @RequestHeader(value="X-Idempotency-Key",required=false)String idempotencyKey,
            HttpServletRequest request){
        internalTokenValidator.assertValid(internalToken);
        String authorization=request.getHeader("Authorization");
        ThrowUtils.throwIf(authorization==null || !authorization.startsWith("Bearer "),ErrorCode.NOT_LOGIN_ERROR);
        User actor=identityService.requireToken(authorization.substring(7));
        ThrowUtils.throwIf(!actor.getId().toString().equals(actorUserId),ErrorCode.FORBIDDEN_ERROR);
        return ResultUtils.success(pictureLifecycleService.generatedRequestStatus(idempotencyKey,actor));
    }
}
