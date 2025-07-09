package com.moonbird.picturebackend.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.moonbird.picturebackend.model.dto.space.SpaceAddRequest;
import com.moonbird.picturebackend.model.dto.space.SpaceQueryRequest;
import com.moonbird.picturebackend.model.entity.Space;
import com.baomidou.mybatisplus.extension.service.IService;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.model.vo.SpaceVO;

import javax.servlet.http.HttpServletRequest;

/**
 * @author admin
 * @description 针对表【space(空间)】的数据库操作Service
 * @createDate 2025-07-07 16:30:13
 */
public interface SpaceService extends IService<Space> {
    /**
     * 空间校验
     *
     * @param space 空间信息
     * @param add   是否为添加
     */
    public void validSpace(Space space, boolean add);

    /**
     * 构造 QueryRequest 对象,将查询体封装为条件查询的 QueryWrapper<Space> 格式
     *
     * @param spaceQueryRequest 查询对象
     * @return 条件查询对象
     */
    public QueryWrapper<Space> getQueryWrapper(SpaceQueryRequest spaceQueryRequest);

    /**
     * space 信息 转化 spaceVO
     * 单条
     *
     * @param space              空间信息
     * @param httpServletRequest
     * @return
     */
    public SpaceVO getSpaceVO(Space space, HttpServletRequest httpServletRequest);

    /**
     * space 信息 转化 spaceVO
     * 列表
     * 用于分页查询
     *
     * @param spacePage          空间信息
     * @param httpServletRequest
     * @return
     */
    public Page<SpaceVO> getSpaceVOPage(Page<Space> spacePage, HttpServletRequest httpServletRequest);


    public void fillSpaceBySpaceLevel(Space space);

    /***
     * 增加空间
     * @param spaceAddRequest
     * @param loginUser
     * @return
     */
    long addSpace(SpaceAddRequest spaceAddRequest, User loginUser);
}
