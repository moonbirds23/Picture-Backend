package com.moonbird.picturebackend.config;

import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import org.springframework.stereotype.Component;

import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Rejects requests whose presented token does not match the configured
 * internal service token. Comparison is constant-time and a blank configured
 * token always rejects (no default pass-through).
 */
@Component
public class InternalTokenValidator {

    @Resource
    private InternalServiceProperties properties;

    /**
     * Assert the presented header value matches the configured token.
     *
     * @param presented token from the {@code X-Internal-Token} header
     */
    public void assertValid(String presented) {
        String expected = properties.getToken();
        if (StrUtil.isBlank(expected)) {
            throw new BusinessException(ErrorCode.FORBIDDEN_ERROR, "内部服务令牌未配置");
        }
        if (presented == null || !MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                presented.getBytes(StandardCharsets.UTF_8))) {
            throw new BusinessException(ErrorCode.FORBIDDEN_ERROR, "内部服务令牌无效");
        }
    }
}
