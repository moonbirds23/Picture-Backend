package com.moonbird.picturebackend.controller;

import com.moonbird.picturebackend.common.BaseResponse;
import com.moonbird.picturebackend.common.ResultUtils;
import com.moonbird.picturebackend.config.ContentSafetyProperties;
import com.moonbird.picturebackend.config.InternalTokenValidator;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import com.moonbird.picturebackend.moderation.ContentModerationService;
import com.moonbird.picturebackend.moderation.ModerationRequest;
import com.moonbird.picturebackend.service.IdentityService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

@RestController
@RequestMapping("/internal/v1/moderation")
@RequiredArgsConstructor
public class InternalModerationController {
    private final InternalTokenValidator internalToken;
    private final IdentityService identity;
    private final ContentModerationService moderation;
    private final ContentSafetyProperties properties;

    public record TextRequest(String scene, String subjectRef, String content) {}
    public record TextResult(String decision, String label, String subLabel, Integer score,
                             String provider, String providerRequestId, String policyVersion,
                             java.time.Instant checkedAt, boolean cached) {}

    @PostMapping("/text")
    public BaseResponse<TextResult> text(@RequestBody TextRequest input,
            @RequestHeader(value="X-Internal-Token", required=false) String token,
            @RequestHeader(value="X-Actor-User-Id", required=false) String actorId,
            @RequestHeader(value="X-Idempotency-Key", required=false) String idempotencyKey,
            HttpServletRequest request) {
        internalToken.assertValid(token);
        String authorization = request.getHeader("Authorization");
        ThrowUtils.throwIf(authorization == null || !authorization.startsWith("Bearer "), ErrorCode.NOT_LOGIN_ERROR);
        var actor = identity.requireToken(authorization.substring(7));
        ThrowUtils.throwIf(actorId == null || !actor.getId().toString().equals(actorId), ErrorCode.FORBIDDEN_ERROR);
        ThrowUtils.throwIf(input == null || !"AI_PROMPT".equals(input.scene())
                || input.subjectRef() == null || input.subjectRef().isBlank()
                || input.subjectRef().length() > 128 || input.content() == null || input.content().isBlank(),
                ErrorCode.PARAMS_ERROR);
        ThrowUtils.throwIf(input.content().length() > properties.getMaxTextChars(), ErrorCode.PARAMS_ERROR,
                "文本超过内容安全审核上限");
        ThrowUtils.throwIf(idempotencyKey == null || idempotencyKey.isBlank(), ErrorCode.PARAMS_ERROR,
                "缺少幂等键 X-Idempotency-Key");
        var assessed = moderation.assessTextIdempotent(ModerationRequest.text(actor.getId(), input.subjectRef(),
                sha256(input.content()), input.content()), idempotencyKey);
        var result = assessed.result();
        return ResultUtils.success(new TextResult(result.decision().name(), result.label(), result.subLabel(),
                result.score(), result.provider(), result.providerRequestId(), assessed.policyVersion(),
                result.checkedAt(), assessed.cached()));
    }

    private static String sha256(String content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
