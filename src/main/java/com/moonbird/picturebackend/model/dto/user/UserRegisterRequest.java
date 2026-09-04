package com.moonbird.picturebackend.model.dto.user;

import lombok.Data;

import java.io.Serializable;

/**
 * 用户注册请求
 **/

@Data
public class UserRegisterRequest implements Serializable {

    private static final long serialVersionUID = -6976499344063477786L;

    /**
     * 账号
     */
    private String userAccount;

    /***
     * 确认密码
     */
    private String checkPassword;

    /**
     * 密码
     */
    private String userPassword;

}
