package com.moonbird.picturebackend.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.moonbird.picturebackend.annotation.AuthCheck;
import com.moonbird.picturebackend.common.BaseResponse;
import com.moonbird.picturebackend.common.DeleteRequest;
import com.moonbird.picturebackend.common.PageRequest;
import com.moonbird.picturebackend.common.ResultUtils;
import com.moonbird.picturebackend.constant.UserConstant;
import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import com.moonbird.picturebackend.model.dto.user.*;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.model.vo.LoginUserVO;
import com.moonbird.picturebackend.model.vo.UserVO;
import com.moonbird.picturebackend.service.UserService;
import org.springframework.beans.BeanUtils;
import org.springframework.web.bind.annotation.*;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;

/**
 * @author chenyongtian
 * @Desc
 * @Date 2025/5/22 14:08
 **/
// Legacy routes retired by Stage D; retained code is not registered as a controller.
@RequestMapping("/api/v1/user")
public class UserController {

    //Resource 与 Autowired 的区别
    @Resource
    private UserService userService;


    /**
     * 注册
     *
     * @param userRegisterRequest 注册请求参数
     * @return 返回Id
     */
    @PostMapping("/register")
    public BaseResponse<Long> userRegister(@RequestBody UserRegisterRequest userRegisterRequest) {
        ThrowUtils.throwIf(userRegisterRequest == null, ErrorCode.PARAMS_ERROR, "注册请求参数为空");
        long result = userService.userRegister(userRegisterRequest.getUserAccount(), userRegisterRequest.getUserPassword(), userRegisterRequest.getCheckPassword());
        return ResultUtils.success(result);
    }

    /**
     * 用户登录
     *
     * @param userLogin 用户登录信息
     * @return 返回
     */
    @PostMapping("/login")
    public BaseResponse<LoginUserVO> userLogin(@RequestBody UserLoginRequest userLogin, HttpServletRequest request) {
        ThrowUtils.throwIf(userLogin == null, ErrorCode.PARAMS_ERROR, "登录请求参数为空");
        LoginUserVO result = userService.userLogin(userLogin.getUserAccount(), userLogin.getUserPassword(), request);
        return ResultUtils.success(result);
    }

    /**
     * 获取用户登录状态信息
     */
    @GetMapping("/get/login")
    public BaseResponse<LoginUserVO> getLoginUser(HttpServletRequest request) {
        ThrowUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR, "请求参数为空");
        User user = userService.getLoginUser(request);
        LoginUserVO result = userService.getLoginUserVO(user);
        return ResultUtils.success(result);
    }

    /**
     * 用户状态注册
     *
     * @param request r
     * @return Bool
     */
    @PostMapping("/logout")
    public BaseResponse<Boolean> userLogout(HttpServletRequest request) {
        ThrowUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR, "请求参数为空");
        Boolean result = userService.logout(request);
        return ResultUtils.success(result);
    }

    /**
     * 创建用户（仅管理员）
     */
    @PostMapping("/add")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Long> addUser(@RequestBody UserAddRequest userAddRequest) {
        ThrowUtils.throwIf(userAddRequest == null, ErrorCode.PARAMS_ERROR);
        ThrowUtils.throwIf(userAddRequest.getUserPassword() == null
                || userAddRequest.getUserPassword().length() < 8, ErrorCode.PARAMS_ERROR, "初始密码不能少于 8 位");
        User user = new User();
        BeanUtils.copyProperties(userAddRequest, user);
        String encryptPassword = userService.GetEncryptPassword(userAddRequest.getUserPassword());
        user.setUserPassword(encryptPassword);
        //将user插入SQL数据库，返回成功或失败
        boolean result = userService.save(user);
        //如果失败就报错
        ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR);
        return ResultUtils.success(user.getId());
    }

    /**
     * 根据 id 获取用户信息（仅管理员）
     */
    @GetMapping("/get")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<User> getUserById(long id) {
        ThrowUtils.throwIf(id <= 0, ErrorCode.PARAMS_ERROR);
        User user = userService.getById(id);
        ThrowUtils.throwIf(user == null, ErrorCode.NOT_FOUND_ERROR);
        return ResultUtils.success(user);
    }

    /**
     * 根据 id 获取包装类
     */
    @GetMapping("/get/vo")
    public BaseResponse<UserVO> getUserVOById(long id) {
        //通过getUserById获取User类
        BaseResponse<User> response = getUserById(id);
        User user = response.getData();
        //将User类转为UserVO类
        return ResultUtils.success(userService.getUserVO(user));
    }

    /**
     * 删除用户（仅管理员）
     */
    @PostMapping("/delete")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Boolean> deleteUser(@RequestBody DeleteRequest deleteRequest) {
        if (deleteRequest == null || deleteRequest.getId() <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        boolean b = userService.removeById(deleteRequest.getId());
        return ResultUtils.success(b);
    }

    /**
     * 更新用户（仅管理员）
     */
    @PostMapping("/update")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Boolean> updateUser(@RequestBody UserUpdateRequest userUpdateRequest) {
        if (userUpdateRequest == null || userUpdateRequest.getId() == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        User user = new User();
        BeanUtils.copyProperties(userUpdateRequest, user);
        boolean result = userService.updateById(user);
        ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR);
        return ResultUtils.success(true);
    }

    /**
     * 分页获取用户封装列表（仅管理员）
     *
     * @param userQueryRequest 查询请求参数
     */
    @PostMapping("/list/page/vo")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Page<UserVO>> listUserVOByPage(@RequestBody UserQueryRequest userQueryRequest) {
        ThrowUtils.throwIf(userQueryRequest == null, ErrorCode.PARAMS_ERROR);
        //1.获取页面大小和当前页号信息：current，pageSize
        Long current = userQueryRequest.getCurrent();
        Long pageSize = userQueryRequest.getPageSize();
        //2.service.page(page,wrapper查询条件)，获得页面内容：userPage
        Page<User> userPage = userService.page(new Page<>(current, pageSize), userService.getQueryWrapper(userQueryRequest));
        //3.将Page<User>转为 Page<UserVO>格式封装为List<UserVO>：userVOList
        List<UserVO> userVOList = userService.getUserVOList(userPage.getRecords());
        //4.获取总页数等信息和页面信息封装为Page<UserVO>格式：userVOPage
        Page<UserVO> userVOPage = new Page<>(current, pageSize, userPage.getTotal());
        userVOPage.setRecords(userVOList);
        //5.返回userVOPage
        return ResultUtils.success(userVOPage);
    }
}
