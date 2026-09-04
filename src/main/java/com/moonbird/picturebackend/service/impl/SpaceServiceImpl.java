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
import com.moonbird.picturebackend.mapper.SpaceMapper;
import com.moonbird.picturebackend.model.dto.space.SpaceAddRequest;
import com.moonbird.picturebackend.model.dto.space.SpaceQueryRequest;
import com.moonbird.picturebackend.model.entity.Space;
import com.moonbird.picturebackend.model.entity.SpaceUser;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.model.enums.SpaceLevelEnum;
import com.moonbird.picturebackend.model.enums.SpaceRoleEnum;
import com.moonbird.picturebackend.model.enums.SpaceTypeEnum;
import com.moonbird.picturebackend.model.vo.SpaceVO;
import com.moonbird.picturebackend.model.vo.UserVO;
import com.moonbird.picturebackend.service.SpaceService;
import com.moonbird.picturebackend.service.SpaceUserService;
import com.moonbird.picturebackend.service.UserService;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * @author admin
 * @description 针对表【space(空间)】的数据库操作Service实现
 * @createDate 2025-07-07 16:30:13
 */
@Service
public class SpaceServiceImpl extends ServiceImpl<SpaceMapper, Space>
        implements SpaceService {

    @Resource
    private UserService userService;
    @Resource
    private TransactionTemplate transactionTemplate;
    @Resource
    private SpaceUserService spaceUserService;

    @Override
    public void validSpace(Space space, boolean add) {
        ThrowUtils.throwIf(space == null, ErrorCode.PARAMS_ERROR);
        // 从对象中取值
        Integer spaceLevel = space.getSpaceLevel();
        String spaceName = space.getSpaceName();
        Integer spaceType = space.getSpaceType();
        // 新增空间校准
        ThrowUtils.throwIf(spaceLevel == null, ErrorCode.PARAMS_ERROR, "空间等级不能为空");
        ThrowUtils.throwIf(spaceName == null, ErrorCode.PARAMS_ERROR, "空间名称不能为空");
        ThrowUtils.throwIf(spaceType == null, ErrorCode.PARAMS_ERROR, "空间类型不能为空");
        SpaceLevelEnum spaceLevelEnum = SpaceLevelEnum.getEnumByValue(spaceLevel);
        SpaceTypeEnum spaceTypeEnum = SpaceTypeEnum.getEnumByValue(spaceType);
        if (!add) {
            // 更新空间
            if (StrUtil.isNotBlank(spaceName) && spaceName.length() > 20) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "空间名称太长");
            }
            if (spaceType != null && spaceTypeEnum == null) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "空间类型不存在");
            }
        }
    }

    @Override
    public QueryWrapper<Space> getQueryWrapper(SpaceQueryRequest spaceQueryRequest) {
        QueryWrapper<Space> queryWrapper = new QueryWrapper<>();
        if (spaceQueryRequest == null) {
            return queryWrapper;
        }
        // 从对象中取值
        Long id = spaceQueryRequest.getId();
        Long userId = spaceQueryRequest.getUserId();
        String spaceName = spaceQueryRequest.getSpaceName();
        Integer spaceLevel = spaceQueryRequest.getSpaceLevel();
        String sortField = spaceQueryRequest.getSortField();
        String sortOrder = spaceQueryRequest.getSortOrder();

        // 审核信息
        queryWrapper.eq(ObjUtil.isNotEmpty(id), "id", id);
        queryWrapper.eq(ObjUtil.isNotEmpty(userId), "owner_user_id", userId);
        queryWrapper.like(StrUtil.isNotBlank(spaceName), "name", spaceName);
        queryWrapper.eq(ObjUtil.isNotEmpty(spaceLevel), "space_level", spaceLevel);
        // 排序
        queryWrapper.orderBy(StrUtil.isNotEmpty(sortField), sortOrder.equals("ascend"), StrUtil.toUnderlineCase(sortField));
        return queryWrapper;
    }

    @Override
    public SpaceVO getSpaceVO(Space space, HttpServletRequest httpServletRequest) {
        // 对象转封装类
        SpaceVO spaceVO = SpaceVO.objToVo(space);
        // 关联查询用户信息
        Long userId = space.getUserId();
        if (userId != null && userId > 0) {
            User user = userService.getById(userId);
            UserVO userVO = userService.getUserVO(user);
            spaceVO.setUser(userVO);
        }
        return spaceVO;
    }

    @Override
    public Page<SpaceVO> getSpaceVOPage(Page<Space> spacePage, HttpServletRequest httpServletRequest) {
        List<Space> spaceList = spacePage.getRecords();
        Page<SpaceVO> spaceVOPage = new Page<>(spacePage.getCurrent(), spacePage.getSize());
        if (CollUtil.isEmpty(spaceList)) {
            return spaceVOPage;
        }
        List<SpaceVO> spaceVOList = spaceList.stream().map(SpaceVO::objToVo).collect(Collectors.toList());
        // 因为在上述的VO转换中，Space中没有User,但是SpaceVO中要求有User，且要转化为UserVO的形式
        // 所以需要从Space中获取id列表去查询 User列表，并且转为 UserVO列表 的格式存入Page中 
        List<Long> spaceIdList = spaceList.stream().map(Space::getId).collect(Collectors.toList());
        List<User> userList = userService.listByIds(spaceIdList);
        // Map<userId,对应的List<User>>
        Map<Long, List<User>> spaceMap = userList.stream().collect(Collectors.groupingBy(User::getId));
        // 将 List 中的这些 user 转为 userVO 存入 spaceVOList
        spaceVOList.forEach(spaceVO -> {
            Long id = spaceVO.getId();
            User user = null;
            if (spaceMap.containsKey(id)) {
                user = spaceMap.get(id).get(0);
            }
            spaceVO.setUser(userService.getUserVO(user));
        });
        spaceVOPage.setRecords(spaceVOList);
        return spaceVOPage;
    }

    /**
     * 自动为没有设置空间大小的空间设置默认等级空间的空间容量
     * 而管理员设置的空间大小不会改变
     *
     * @param space
     */
    @Override
    public void fillSpaceBySpaceLevel(Space space) {
        SpaceLevelEnum spaceLevelEnum = SpaceLevelEnum.getEnumByValue(space.getSpaceLevel());
        if (spaceLevelEnum != null) {
            Long maxCount = space.getMaxCount();
            if (maxCount == null) {
                maxCount = spaceLevelEnum.getMaxCount();
                space.setMaxCount(maxCount);
            }
            Long maxSize = space.getMaxSize();
            if (maxSize == null) {
                maxSize = spaceLevelEnum.getMaxSize();
                space.setMaxSize(maxSize);
            }
        }
    }

    @Override
    public long addSpace(SpaceAddRequest spaceAddRequest, User loginUser) {
        // 1. 将实体类和DTO进行转换
        Space space = new Space();
        BeanUtils.copyProperties(spaceAddRequest, space);
        // 2. 对空间名字、空间等级、空间大小、用户等进行初始化
        if (StrUtil.isBlank(space.getSpaceName())) {
            space.setSpaceName("默认空间");
        }
        if (spaceAddRequest.getSpaceLevel() == null) {
            space.setSpaceLevel(SpaceLevelEnum.COMMON.getValue());
        }
        if (spaceAddRequest.getSpaceType() == null) {
            space.setSpaceType(SpaceTypeEnum.PRIVATE.getValue());
        }
        Long userId = loginUser.getId();
        fillSpaceBySpaceLevel(space);
        validSpace(space, false);
        space.setUserId(userId);
        // 3. 校验数据：大小、空间以及用户
        // 4. 防止用户多开空间：设置锁
        // 多开场景：同一个用户连续多次请求，不同线程中同时进行对这段代码的判断，同时判断exist存在，那么就会创建多个空间
        String lock = (userId + ":" + space.getSpaceType()).intern();
        synchronized (lock) {
            Long newSpaceId = transactionTemplate.execute(status -> {
                // 查询是否存在
                boolean exists = this.lambdaQuery()
                        // 同时查询是否拥有多个私有空间或者团体空间
                        // 用户在创建该空间时，1.查询用户在数据库中是否存在该userId的空间 2.查询新创建的空间类型与已存在空间类型相同
                        // 如果满足上述条件 则说明用户同种空间类型创建了两个，则此次创建失败
                        .eq(Space::getOwnerUserId, userId)
                        .eq(Space::getSpaceKind, space.getSpaceKind())
                        .exists();
                ThrowUtils.throwIf(exists, ErrorCode.OPERATION_ERROR, "每个用户仅能有一个私有空间");
                // 写入数据库
                boolean result = this.save(space);
                ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR);
                if (SpaceTypeEnum.TEAM.getValue() == space.getSpaceType()) {
                    // 创建空间时如果该空间是团队空间，则关联新增团队成员记录
                    SpaceUser spaceUser = new SpaceUser();
                    spaceUser.setSpaceId(space.getId());
                    spaceUser.setUserId(userId);
                    spaceUser.setSpaceRole(SpaceRoleEnum.ADMIN.getValue());
                    result = spaceUserService.save(spaceUser);
                    ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR, "创建团队成员记录失败");
                }
                // 返回新写入的数据 id
                return space.getId();
            });
            // 返回结果是包装类，可以做一些处理
            return Optional.ofNullable(newSpaceId).orElse(-1L);
        }
    }


}
