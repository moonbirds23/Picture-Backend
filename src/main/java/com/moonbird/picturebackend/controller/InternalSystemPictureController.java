package com.moonbird.picturebackend.controller;

import cn.hutool.json.JSONUtil;
import com.moonbird.picturebackend.common.BaseResponse;
import com.moonbird.picturebackend.common.ResultUtils;
import com.moonbird.picturebackend.config.InternalTokenValidator;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import com.moonbird.picturebackend.manager.CosManager;
import com.moonbird.picturebackend.model.entity.Picture;
import com.moonbird.picturebackend.mq.PictureEventConstants;
import com.moonbird.picturebackend.service.PictureService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Service-to-service internal endpoints for asynchronous background consumers (e.g., RabbitMQ
 * indexing workers in {@code ai-agent}) that do NOT carry live user Bearer tokens.
 *
 * <p>Blocked from public access by Nginx {@code location ^~ /internal/ { return 404; }} and
 * authenticated with constant-time {@code X-Internal-Token} + {@code X-System-Principal}.</p>
 */
@RestController
@RequestMapping("/internal/v1/system/pictures")
@RequiredArgsConstructor
public class InternalSystemPictureController {

    private final InternalTokenValidator tokenValidator;
    private final PictureService pictureService;
    private final CosManager cosManager;
    private final JdbcTemplate jdbcTemplate;

    public record ProfileStatusRequest(Long sourceVersion, String profileStatus, String vectorStatus) {}

    private void requireSystemPrincipal(HttpServletRequest request) {
        tokenValidator.assertValid(request.getHeader("X-Internal-Token"));
        String principal = request.getHeader("X-System-Principal");
        ThrowUtils.throwIf(!PictureEventConstants.SYSTEM_PRINCIPAL_AI_INDEXER.equals(principal),
                ErrorCode.FORBIDDEN_ERROR, "非法系统调用主体");
    }

    @GetMapping("/{pictureId}/metadata")
    public BaseResponse<Map<String, Object>> metadata(@PathVariable Long pictureId, HttpServletRequest request) {
        requireSystemPrincipal(request);
        Picture picture = pictureService.getById(pictureId);
        ThrowUtils.throwIf(picture == null || picture.getDeletedAt() != null, ErrorCode.NOT_FOUND_ERROR);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", picture.getId());
        data.put("ownerUserId", picture.getOwnerUserId());
        data.put("spaceId", picture.getSpaceId());
        data.put("name", picture.getName());
        data.put("introduction", picture.getIntroduction());
        data.put("category", picture.getCategory());
        data.put("tags", picture.getTags() == null ? List.of() : JSONUtil.toList(picture.getTags(), String.class));
        data.put("picSize", picture.getPicSize());
        data.put("picWidth", picture.getPicWidth());
        data.put("picHeight", picture.getPicHeight());
        data.put("picScale", picture.getPicScale());
        data.put("picFormat", picture.getPicFormat());
        data.put("picHash", picture.getPicHash());
        data.put("sourceType", picture.getSourceType());
        data.put("storageLocation", picture.getStorageLocation());
        data.put("visibility", picture.getVisibility());
        data.put("reviewState", picture.getReviewState());
        data.put("moderationState", picture.getModerationState());
        data.put("resourceVersion", String.valueOf(picture.getResourceVersion()));
        return ResultUtils.success(data);
    }

    @GetMapping("/{pictureId}/content")
    public void content(@PathVariable Long pictureId, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        requireSystemPrincipal(request);
        Picture picture = pictureService.getById(pictureId);
        ThrowUtils.throwIf(picture == null || picture.getDeletedAt() != null, ErrorCode.NOT_FOUND_ERROR);
        ThrowUtils.throwIf(!"PASS".equals(picture.getModerationState())
                        || !Objects.equals(picture.getResourceVersion(), picture.getModeratedResourceVersion()),
                ErrorCode.FORBIDDEN_ERROR, "未通过安全审核的图片不允许送入 AI 索引");
        var object = cosManager.getObject(picture.getObjectKey());
        response.setContentType(object.getObjectMetadata().getContentType());
        response.setHeader("Cache-Control", "private, no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        try (var input = object.getObjectContent()) {
            input.transferTo(response.getOutputStream());
        }
    }

    @PostMapping("/{pictureId}/profile-status")
    public BaseResponse<Boolean> reportProfileStatus(@PathVariable Long pictureId,
                                                     @RequestBody ProfileStatusRequest body,
                                                     HttpServletRequest request) {
        requireSystemPrincipal(request);
        Picture picture = pictureService.getById(pictureId);
        ThrowUtils.throwIf(picture == null || picture.getDeletedAt() != null, ErrorCode.NOT_FOUND_ERROR);
        ThrowUtils.throwIf(body == null || body.sourceVersion() == null || body.sourceVersion() < 1
                        || !Set.of("READY", "FAILED").contains(body.profileStatus())
                        || !Set.of("PENDING", "READY", "FAILED").contains(body.vectorStatus()),
                ErrorCode.PARAMS_ERROR);
        ThrowUtils.throwIf(!Objects.equals(picture.getResourceVersion(), body.sourceVersion()),
                ErrorCode.CONFLICT_ERROR, "图片版本已变化，派生状态已过期");
        jdbcTemplate.update("""
                INSERT INTO core.picture_ai_status(picture_id, source_version, profile_status, vector_status)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (picture_id) DO UPDATE
                SET source_version = EXCLUDED.source_version,
                    profile_status = EXCLUDED.profile_status,
                    vector_status = EXCLUDED.vector_status,
                    updated_at = NOW()
                """, pictureId, body.sourceVersion(), body.profileStatus(), body.vectorStatus());
        return ResultUtils.success(true);
    }
}
