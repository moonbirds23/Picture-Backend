package com.moonbird.picturebackend.common;

import com.moonbird.picturebackend.exception.ErrorCode;
import lombok.Data;

import java.io.Serializable;

/**
 * 全局响应封装类
 * 返回响应码、响应数据、响应信息，其中数据类型并不清楚，需要用T来表示
 *
 * @author chenyongtian
 * @Desc
 * @Date 2025/5/20 13:56
 **/
@Data
public class BaseResponse<T> implements Serializable {
    private int code;
    private T data;
    private String message;

    /**
     * 响应
     *
     * @param code    响应码
     * @param data    响应数据
     * @param message 响应信息
     */
    public BaseResponse(int code, T data, String message) {
        this.code = code;
        this.data = data;
        this.message = message;
    }

    /**
     * 响应
     * 返回自定义响应码与数据
     *
     * @param code 响应码
     * @param data 数据
     */
    public BaseResponse(int code, T data) {
        this(code, data, "");
    }

    /**
     * 响应错误
     * 返回错误码，与对应的错误信息
     *
     * @param errorCode 错误码
     */
    public BaseResponse(ErrorCode errorCode) {
        this(errorCode.getCode(), null, errorCode.getMessage());
    }

}
