package com.moonbird.picturebackend.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.moonbird.picturebackend.model.dto.user.UserQueryRequest;
import com.moonbird.picturebackend.model.entity.User;
import com.baomidou.mybatisplus.extension.service.IService;
import com.moonbird.picturebackend.model.vo.LoginUserVO;
import com.moonbird.picturebackend.model.vo.UserVO;

import javax.servlet.http.HttpServletRequest;
import java.util.List;

/**
 * @author 17153
 * @description 针对表【user(用户)】的数据库操作Service
 * @createDate 2025-05-22 13:38:49
 */
public interface UserService extends IService<User> {
    /**
     * 用户注册
     *
     * @param userAccount   用户账户
     * @param userPassword  用户密码
     * @param checkPassword 确认密码
     * @return 用户id
     */
    Long userRegister(String userAccount, String userPassword, String checkPassword);

    /**
     * 获取加密后的算法
     *
     * @param userPassword
     * @return
     */
    String GetEncryptPassword(String userPassword);

    /**
     * 用户登录
     *
     * @param userAccount  用户账户
     * @param userPassword 用户密码
     * @param request
     * @return 脱敏后的用户信息
     */
    LoginUserVO userLogin(String userAccount, String userPassword, HttpServletRequest request);

    /**
     * 将用户信息转为VO信息
     *
     * @param user 用户
     * @return LoginUserVO
     */
    LoginUserVO getLoginUserVO(User user);

    /**
     * 将用户信息转为VO信息
     *
     * @param user 用户
     * @return UserVO
     */
    UserVO getUserVO(User user);

    /**
     * 将用户信息转为VO信息
     *
     * @param userList 用户列表
     * @return List<UserVO>
     */
    List<UserVO> getUserVOList(List<User> userList);

    /**
     * 构造QueryRequest对象,将查询体封装为条件查询的QueryWrapper<User>格式
     *
     * @param userQueryRequest QueryRequest对象
     * @return QueryWrapper<User>
     */
    public QueryWrapper<User> getQueryWrapper(UserQueryRequest userQueryRequest);

    /**
     * 获取登录用户信息
     */
    User getLoginUser(HttpServletRequest request);

    /**
     * 用户登录注册
     */
    Boolean logout(HttpServletRequest request);

    /**
     * 判断用户是否为管理员
     *
     * @param user 用户信息
     * @return ture则为管理员
     */
    public boolean isAdmin(User user);

}
