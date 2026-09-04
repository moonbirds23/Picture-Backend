package com.moonbird.picturebackend.controller;

import com.moonbird.picturebackend.common.*;
import com.moonbird.picturebackend.exception.*;
import com.moonbird.picturebackend.service.IdentityService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/users")
@RequiredArgsConstructor
public class AdminUserController {
    private final IdentityService identity;
    private final JdbcTemplate jdbc;
    public record Status(String status) {}
    public record Role(String role) {}

    @GetMapping
    public BaseResponse<?> list(@RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int pageSize) {
        ThrowUtils.throwIf(!"ADMIN".equals(identity.requireCurrent().getRole()), ErrorCode.FORBIDDEN_ERROR);
        ThrowUtils.throwIf(page < 1 || pageSize < 1 || pageSize > 100, ErrorCode.PARAMS_ERROR);
        return ResultUtils.success(java.util.Map.of("records", jdbc.queryForList(
                "SELECT id,user_account AS account,display_name,role,status FROM core.app_user WHERE deleted_at IS NULL ORDER BY id LIMIT ? OFFSET ?",
                pageSize, (long)(page-1)*pageSize), "page",page,"pageSize",pageSize,
                "total",jdbc.queryForObject("SELECT COUNT(*) FROM core.app_user WHERE deleted_at IS NULL",Long.class)));
    }
    @PatchMapping("/{userId}/status")
    public BaseResponse<Boolean> status(@PathVariable Long userId, @RequestBody Status body) {
        identity.changeSecurity(userId,"status",body.status());
        return ResultUtils.success(true);
    }
    @PatchMapping("/{userId}/role")
    public BaseResponse<Boolean> role(@PathVariable Long userId, @RequestBody Role body) {
        identity.changeSecurity(userId,"role",body.role());
        return ResultUtils.success(true);
    }
}

