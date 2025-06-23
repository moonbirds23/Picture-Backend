package com.moonbird.picturebackend.common;

import com.moonbird.picturebackend.exception.ErrorCode;

/**
 * 响应结果封装
 */
public class ResultUtils {
    /**
     * 响应成功
     *
     * @param data 返回数据
     * @param <T>  数据类型
     * @return 响应
     */
    public static <T> BaseResponse<T> success(T data) {
        return new BaseResponse<>(200, data, "OK");
    }

    /**
     * 响应失败
     * 只返回错误码与对应错误信息，没有数据返回
     *
     * @param errorCode 错误码
     * @return 响应
     */
    public static BaseResponse<?> error(ErrorCode errorCode) {
        return new BaseResponse<>(errorCode);
    }

    /**
     * 响应失败
     * 返回自定义错误码，自定义错误信息，反应数据为空
     *
     * @param code    错误码
     * @param message 错误信息
     * @return 响应
     */
    public static BaseResponse<?> error(int code, String message) {
        return new BaseResponse<>(code, null, message);

    }

    /**
     * 响应失败
     * 返回错误码，自定义信息，反应数据为空
     *
     * @param errorCode 错误码
     * @param message   错误信息
     * @return 响应
     */
    public static BaseResponse<?> error(ErrorCode errorCode, String message) {
        return new BaseResponse<>(errorCode.getCode(), null, message);
    }
}
