package com.moonbird.picturebackend.model.dto.user;

import lombok.Data;

import java.io.Serializable;

/**
 * @author chenyongtian
 * @Desc
 * @Date 2025/5/22 15:40
 **/
@Data
public class UserLoginRequest implements Serializable {

    private static final long serialVersionUID = -6976499344063477786L;

    /**
     * 账号
     */
    private String userAccount;

    /**
     * 密码
     */
    private String userPassword;


}
