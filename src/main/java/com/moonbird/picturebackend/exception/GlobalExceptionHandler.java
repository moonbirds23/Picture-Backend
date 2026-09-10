package com.moonbird.picturebackend.exception;

import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.exception.NotPermissionException;
import com.moonbird.picturebackend.common.BaseResponse;
import com.moonbird.picturebackend.common.ResultUtils;
import lombok.extern.slf4j.Slf4j;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/**
 * 防止意料之外的异常，利用AOP切面对全局业务异常和RuntimeException异常进行捕获
 * 可以避免返回给前端的信息错乱
 **/
//写一些切点
@RestControllerAdvice
@Slf4j
@RequiredArgsConstructor
public class GlobalExceptionHandler {

    private final com.moonbird.picturebackend.config.PictureUploadProperties uploadProperties;

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public BaseResponse<?> maxUploadSizeExceededException(
            MaxUploadSizeExceededException e, jakarta.servlet.http.HttpServletResponse response) {
        response.setStatus(413);
        log.warn("Upload rejected by multipart limit");
        return ResultUtils.error(ErrorCode.PARAMS_ERROR,
                "图片大小不能超过 " + uploadProperties.getMaxImageSize().toMegabytes() + "MB");
    }

    @ExceptionHandler(BusinessException.class)
    public BaseResponse<?> businessExceptionHandler(BusinessException e, jakarta.servlet.http.HttpServletResponse response) {
        if (e.getCode() == 40100) response.setStatus(401);
        if (e.getCode() == 40101 || e.getCode() == 40300) response.setStatus(403);
        log.warn("BusinessException code={}", e.getCode());
        return ResultUtils.error(e.getCode(), e.getMessage());
    }

    @ExceptionHandler(RuntimeException.class)
    public BaseResponse<?> runtimeExceptionHandler(RuntimeException e, jakarta.servlet.http.HttpServletResponse response) {
        response.setStatus(e instanceof org.springframework.dao.DataAccessException ? 503 : 500);
        log.error("RuntimeException type={}", e.getClass().getSimpleName());
        return ResultUtils.error(ErrorCode.SYSTEM_ERROR, "系统错误");
    }

    @ExceptionHandler(NotLoginException.class)
    public BaseResponse<?> notLoginException(NotLoginException e, jakarta.servlet.http.HttpServletResponse response) {
        response.setStatus(401);
        return ResultUtils.error(ErrorCode.NOT_LOGIN_ERROR, "未登录或登录已失效");
    }

    @ExceptionHandler(NotPermissionException.class)
    public BaseResponse<?> notPermissionExceptionHandler(NotPermissionException e, jakarta.servlet.http.HttpServletResponse response) {
        response.setStatus(403);
        return ResultUtils.error(ErrorCode.FORBIDDEN_ERROR);
    }

}
