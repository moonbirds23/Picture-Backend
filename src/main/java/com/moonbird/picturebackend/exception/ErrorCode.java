package com.moonbird.picturebackend.exception;

import lombok.Getter;

/**
 * 自定义常见异常
 * 状态码与对应的报错信息
 */
@Getter
public enum ErrorCode {

    SUCCESS(0, "ok"),
    PARAMS_ERROR(40000, "请求参数错误"),
    NOT_LOGIN_ERROR(40100, "未登录"),
    NO_AUTH_ERROR(40101, "无权限"),
    NOT_FOUND_ERROR(40400, "请求数据不存在"),
    CONFLICT_ERROR(40900, "请求状态冲突"),
    FORBIDDEN_ERROR(40300, "禁止访问"),
    INTERNAL_SERVICE_ERROR(50200, "内部服务调用失败"),
    SYSTEM_ERROR(50000, "系统内部异常"),
    OPERATION_ERROR(50001, "操作失败");
    //错误码的定义逻辑
    //通用代码

    /**
     * 状态码
     */
    private final int code;

    /**
     * 信息
     */
    private final String message;

    ErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }

}
