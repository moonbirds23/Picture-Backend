package com.moonbird.picturebackend.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.moonbird.picturebackend.common.*;
import com.moonbird.picturebackend.exception.*;
import com.moonbird.picturebackend.service.*;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {
    private final UserService users;
    private final IdentityService identity;
    @org.springframework.beans.factory.annotation.Value("${PUBLIC_REGISTRATION_ENABLED:true}")
    private boolean publicRegistrationEnabled = true;
    public record Register(String account, String password, String confirmPassword, String displayName) {}
    public record Login(String account, String password) {}
    public record LoginResult(String token, IdentityService.Summary user) {}

    @PostMapping("/register")
    public BaseResponse<Long> register(@RequestBody Register input) {
        ThrowUtils.throwIf(!publicRegistrationEnabled, ErrorCode.REGISTRATION_DISABLED);
        ThrowUtils.throwIf(input == null, ErrorCode.PARAMS_ERROR);
        ThrowUtils.throwIf(input.displayName() != null && input.displayName().length() > 128, ErrorCode.PARAMS_ERROR);
        Long id = users.userRegister(input.account(), input.password(), input.confirmPassword());
        if (input.displayName() != null && !input.displayName().isBlank()) {
            var update = new com.moonbird.picturebackend.model.entity.User();
            update.setId(id);
            update.setDisplayName(input.displayName());
            update.setUserName(input.displayName());
            users.updateById(update);
        }
        return ResultUtils.success(id);
    }
    @PostMapping("/login")
    public BaseResponse<LoginResult> login(@RequestBody Login input, HttpServletRequest request) {
        ThrowUtils.throwIf(input == null, ErrorCode.PARAMS_ERROR);
        users.userLogin(input.account(), input.password(), request);
        return ResultUtils.success(new LoginResult(StpUtil.getTokenValue(), IdentityService.Summary.of(identity.requireCurrent())));
    }
    @GetMapping("/me")
    public BaseResponse<IdentityService.Summary> me() {
        return ResultUtils.success(IdentityService.Summary.of(identity.requireCurrent()));
    }
    @PostMapping("/logout")
    public BaseResponse<Boolean> logout() {
        identity.requireCurrent();
        StpUtil.logout();
        return ResultUtils.success(true);
    }
}

