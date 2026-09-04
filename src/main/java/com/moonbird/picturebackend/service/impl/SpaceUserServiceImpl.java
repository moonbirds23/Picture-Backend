package com.moonbird.picturebackend.service.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ObjUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import com.moonbird.picturebackend.model.dto.spaceUser.SpaceUserAddRequest;
import com.moonbird.picturebackend.model.dto.spaceUser.SpaceUserQueryRequest;
import com.moonbird.picturebackend.model.entity.Space;
import com.moonbird.picturebackend.model.entity.SpaceUser;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.model.enums.SpaceRoleEnum;
import com.moonbird.picturebackend.model.vo.SpaceUserVO;
import com.moonbird.picturebackend.model.vo.SpaceVO;
import com.moonbird.picturebackend.model.vo.UserVO;
import com.moonbird.picturebackend.service.SpaceService;
import com.moonbird.picturebackend.service.SpaceUserService;
import com.moonbird.picturebackend.mapper.SpaceUserMapper;
import com.moonbird.picturebackend.service.UserService;
import org.springframework.beans.BeanUtils;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * @author admin
 * @description 针对表【space_user(空间用户关联)】的数据库操作Service实现
 * @createDate 2025-08-27 11:00:21
 */
@Service
public class SpaceUserServiceImpl extends ServiceImpl<SpaceUserMapper, SpaceUser>
        implements SpaceUserService {

    @Resource
    @Lazy
    private SpaceService spaceService;

    @Resource
    private UserService userService;

    @Override
    public void validSpaceUser(SpaceUser spaceUser, boolean add) {
        ThrowUtils.throwIf(spaceUser == null, ErrorCode.PARAMS_ERROR, "新增空间用户信息为空");

        if (add) {
            // 表示新增
            // 获取该成员加入空间的信息
            Long userId = spaceUser.getUserId();
            Long spaceId = spaceUser.getSpaceId();
            ThrowUtils.throwIf(userId == null, ErrorCode.PARAMS_ERROR, "成员信息不能为空");
            ThrowUtils.throwIf(spaceId == null, ErrorCode.PARAMS_ERROR, "加入空间信息不能为空");
            Space space = spaceService.getById(spaceId);
            User user = userService.getById(userId);
            ThrowUtils.throwIf(user == null, ErrorCode.PARAMS_ERROR, "加入成员不存在");
            ThrowUtils.throwIf(space == null, ErrorCode.PARAMS_ERROR, "加入空间不存在");
        }
        // 校验空间角色
        String spaceRole = spaceUser.getSpaceRole();
        SpaceRoleEnum enumByValue = SpaceRoleEnum.getEnumByValue(spaceRole);
        if (enumByValue == null && spaceRole != null) {
            // 该空间角色不存在
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "空间角色不存在");
        }
    }

    @Override
    public QueryWrapper<SpaceUser> getQueryWrapper(SpaceUserQueryRequest spaceUserQueryRequest) {
        QueryWrapper<SpaceUser> queryWrapper = new QueryWrapper<>();
        if (spaceUserQueryRequest == null) {
            return queryWrapper;
        }
        // 从对象中取值
        Long id = spaceUserQueryRequest.getId();
        Long spaceId = spaceUserQueryRequest.getSpaceId();
        Long userId = spaceUserQueryRequest.getUserId();
        String spaceRole = spaceUserQueryRequest.getSpaceRole();

        // 审核信息
        queryWrapper.eq(ObjUtil.isNotEmpty(id), "id", id);
        queryWrapper.eq(ObjUtil.isNotEmpty(userId), "user_id", userId);
        queryWrapper.eq(ObjUtil.isNotEmpty(spaceRole), "space_role", spaceRole);
        queryWrapper.eq(ObjUtil.isNotEmpty(spaceId), "space_id", spaceId);

        return queryWrapper;


    }

    @Override
    public SpaceUserVO getSpaceUserVO(SpaceUser spaceUser, HttpServletRequest httpServletRequest) {
        // 对象转封装类
        SpaceUserVO spaceUserVO = SpaceUserVO.objToVo(spaceUser);

        // 关联查询用户信息
        Long userId = spaceUser.getUserId();
        if (userId != null && userId > 0) {
            User user = userService.getById(userId);
            UserVO userVO = userService.getUserVO(user);
            spaceUserVO.setUser(userVO);
        }
        // 关联查询空间信息
        Long spaceId = spaceUser.getSpaceId();
        if (spaceId != null && spaceId > 0) {
            Space space = spaceService.getById(spaceId);
            SpaceVO spaceVO = spaceService.getSpaceVO(space, httpServletRequest);
            spaceUserVO.setSpace(spaceVO);
        }
        return spaceUserVO;
    }

    @Override
    public List<SpaceUserVO> getSpaceUserVOList(List<SpaceUser> spaceUserList) {
        // 判断列表是否为空
        if (spaceUserList == null || spaceUserList.isEmpty()) {
            return Collections.emptyList();
        }
        // 对象列表封装为封装对象列表
        List<SpaceUserVO> spaceUserVOList = spaceUserList.stream().map(SpaceUserVO::objToVo).collect(Collectors.toList());

        // 转换上述VO类中没有传入的User和Space
        // 1.获取User和Space的Id列表
        Set<Long> userIdSet = spaceUserList.stream().map(SpaceUser::getUserId).collect(Collectors.toSet());
        Set<Long> spaceIdSet = spaceUserList.stream().map(SpaceUser::getSpaceId).collect(Collectors.toSet());
        // 2.根据该Id列表去查找对应的User列表和Space列表
        Map<Long, List<User>> usersMap = userService.listByIds(userIdSet).stream().collect(Collectors.groupingBy(User::getId));
        Map<Long, List<Space>> spacesMap = spaceService.listByIds(spaceIdSet).stream().collect(Collectors.groupingBy(Space::getId));

        // 填充 SpaceUserVO 的用户和空间信息
        spaceUserVOList.forEach(spaceUserVO -> {
            Long userId = spaceUserVO.getUserId();
            Long spaceId = spaceUserVO.getSpaceId();
            User user = null;
            Space space = null;
            if (usersMap.containsKey(userId)) {
                user = usersMap.get(userId).get(0);
            }
            spaceUserVO.setUser(userService.getUserVO(user));
            if (spacesMap.containsKey(spaceId)) {
                space = spacesMap.get(spaceId).get(0);
            }
            spaceUserVO.setSpace(SpaceVO.objToVo(space));
        });
        return spaceUserVOList;
    }

    /**
     * 添加成员
     */
    @Override
    public long addSpaceUser(SpaceUserAddRequest spaceUserAddRequest) {
        ThrowUtils.throwIf(spaceUserAddRequest == null, ErrorCode.PARAMS_ERROR, "新增空间用户信息为空");
        // 1. 将实体类和 DTO 进行转换
        SpaceUser spaceUser = new SpaceUser();
        BeanUtils.copyProperties(spaceUserAddRequest, spaceUser);
        // 2. 验证
        validSpaceUser(spaceUser, true);
        // 3.数据库操作
        boolean save = this.save(spaceUser);
        ThrowUtils.throwIf(!save, ErrorCode.PARAMS_ERROR);
        // 4.存储成功返回该用户Id
        return spaceUser.getId();
    }


}

