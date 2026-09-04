package com.moonbird.picturebackend.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.moonbird.picturebackend.model.dto.space.SpaceAddRequest;
import com.moonbird.picturebackend.model.dto.space.SpaceQueryRequest;
import com.moonbird.picturebackend.model.dto.spaceUser.SpaceUserAddRequest;
import com.moonbird.picturebackend.model.dto.spaceUser.SpaceUserQueryRequest;
import com.moonbird.picturebackend.model.entity.Space;
import com.moonbird.picturebackend.model.entity.SpaceUser;
import com.baomidou.mybatisplus.extension.service.IService;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.model.vo.SpaceUserVO;
import com.moonbird.picturebackend.model.vo.SpaceVO;

import javax.servlet.http.HttpServletRequest;
import java.util.List;

/**
 * @author admin
 * @description 针对表【space_user(空间用户关联)】的数据库操作Service
 * @createDate 2025-08-27 11:00:21
 */
public interface SpaceUserService extends IService<SpaceUser> {
    /**
     * 成员校验
     *
     * @param spaceUser 空间信息
     * @param add       是否为添加
     */
    public void validSpaceUser(SpaceUser spaceUser, boolean add);

    /**
     * 构造 QueryRequest 对象,将查询体封装为条件查询的 QueryWrapper<SpaceUser> 格式
     *
     * @param spaceUserQueryRequest 查询对象
     * @return 条件查询对象
     */
    public QueryWrapper<SpaceUser> getQueryWrapper(SpaceUserQueryRequest spaceUserQueryRequest);

    /**
     * SpaceUser 信息 转化 SpaceUserVO
     * 单条
     * 将该成员的用户信息与空间信息进行补充
     *
     * @param spaceUser          空间信息
     * @param httpServletRequest
     * @return
     */
    public SpaceUserVO getSpaceUserVO(SpaceUser spaceUser, HttpServletRequest httpServletRequest);

    /**
     * spaceUser 信息 转化 SpaceUserVO
     * 列表
     *
     * @param spaceUserList      空间信息
     * @return
     */
    public List<SpaceUserVO> getSpaceUserVOList(List<SpaceUser> spaceUserList);


//    public void fillSpaceUserBySpaceLevel(SpaceUser spaceUser);

    /***
     * 增加成员
     * @param spaceUserAddRequest
     * @return
     */
    long addSpaceUser(SpaceUserAddRequest spaceUserAddRequest);
}
