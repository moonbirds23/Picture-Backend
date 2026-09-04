package com.moonbird.picturebackend.controller;

import com.moonbird.picturebackend.common.*;
import com.moonbird.picturebackend.config.InternalTokenValidator;
import com.moonbird.picturebackend.exception.*;
import com.moonbird.picturebackend.service.IdentityService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/internal/v1/auth")
@RequiredArgsConstructor
public class InternalIdentityController {
    private final InternalTokenValidator internalTokenValidator;
    private final IdentityService identity;

    @GetMapping("/identity")
    public BaseResponse<IdentityService.Summary> identity(
            @RequestHeader(value="X-Internal-Token", required=false) String internalToken,
            @RequestHeader(value="Authorization", required=false) String authorization) {
        internalTokenValidator.assertValid(internalToken);
        ThrowUtils.throwIf(authorization == null || !authorization.startsWith("Bearer "), ErrorCode.NOT_LOGIN_ERROR);
        return ResultUtils.success(IdentityService.Summary.of(identity.requireToken(authorization.substring(7))));
    }
}

