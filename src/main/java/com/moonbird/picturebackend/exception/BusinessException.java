package com.moonbird.picturebackend.exception;

import lombok.Getter;

/**
 * 一般不会直接抛出内置的异常RuntimeException
 * 自定义异常来定制化输出错误信息
 */
@Getter
public class BusinessException extends RuntimeException {

    /**
     * 错误码
     */
    private final int code;

    public BusinessException(int code, String message) {
        super(message);
        this.code = code;
        //因为message在RuntimeException中有方法
    }

    public BusinessException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.code = errorCode.getCode();
    }

    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.code = errorCode.getCode();
    }

}
