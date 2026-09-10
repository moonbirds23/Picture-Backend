package com.moonbird.picturebackend.controller;

import com.moonbird.picturebackend.common.BaseResponse;
import com.moonbird.picturebackend.common.ResultUtils;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import com.moonbird.picturebackend.health.AdminSystemHealthFacade;
import com.moonbird.picturebackend.health.ComponentHealth;
import com.moonbird.picturebackend.health.ComponentStatus;
import com.moonbird.picturebackend.service.IdentityService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/admin/system/health")
@RequiredArgsConstructor
public class AdminSystemHealthController {
    private final IdentityService identities;
    private final AdminSystemHealthFacade health;
    public record SystemHealth(ComponentStatus status, List<ComponentHealth> components) {}

    @GetMapping
    public BaseResponse<SystemHealth> health() {
        ThrowUtils.throwIf(!"ADMIN".equals(identities.requireCurrent().getRole()), ErrorCode.FORBIDDEN_ERROR);
        return ResultUtils.success(new SystemHealth(health.aggregateStatus(), health.components()));
    }
}
