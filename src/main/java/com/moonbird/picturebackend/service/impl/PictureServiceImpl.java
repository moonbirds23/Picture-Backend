package com.moonbird.picturebackend.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ObjUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.moonbird.picturebackend.api.aliyunai.model.CreateOutPaintingTaskRequest;
import com.moonbird.picturebackend.api.aliyunai.model.CreateOutPaintingTaskResponse;
import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import com.moonbird.picturebackend.manager.CosManager;
import com.moonbird.picturebackend.manager.upload.FilePictureUpload;
import com.moonbird.picturebackend.manager.upload.PictureUploadTemplate;
import com.moonbird.picturebackend.manager.upload.UrlPictureUpload;
import com.moonbird.picturebackend.model.dto.picture.*;
import com.moonbird.picturebackend.model.dto.file.UploadPictureResult;
import com.moonbird.picturebackend.model.entity.Picture;
import com.moonbird.picturebackend.model.entity.Space;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.model.enums.PictureReviewStatusEnum;
import com.moonbird.picturebackend.model.vo.PictureVO;
import com.moonbird.picturebackend.model.vo.UserVO;
import com.moonbird.picturebackend.service.PictureService;
import com.moonbird.picturebackend.mapper.PictureMapper;
import com.moonbird.picturebackend.service.SpaceService;
import com.moonbird.picturebackend.service.UserService;
import com.moonbird.picturebackend.utils.ColorSimilarUtils;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import java.awt.*;
import java.io.IOException;
import java.util.*;
import java.util.List;
import java.util.stream.Collectors;

/**
 * @author 17153
 * @description 针对表【picture(图片)】的数据库操作Service实现
 * @createDate 2025-05-26 16:11:50
 */
@Service
@Slf4j
public class PictureServiceImpl extends ServiceImpl<PictureMapper, Picture>
        implements PictureService {

//    @Resource
//    private FileManager fileManager;


    @Resource
    private UserService userService;

    @Resource
    private FilePictureUpload filePictureUpload;

    @Resource
    private UrlPictureUpload urlPictureUpload;

    @Resource
    private SpaceService spaceService;

    @Resource
    private CosManager cosManager;

    @Resource
    private TransactionTemplate transactionTemplate;
    @Autowired
    private PictureMapper pictureMapper;
    @Autowired
    private com.moonbird.picturebackend.api.aliyunai.aliYunAiApi aliYunAiApi;


    @Override
    public PictureVO uploadPicture(Object inputSource, PictureUploadRequest pictureUploadRequest, User loginUser) {
        if (inputSource == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "图片为空");
        }
        ThrowUtils.throwIf(loginUser == null, ErrorCode.NO_AUTH_ERROR);
        // 判断是否上传为私人空间，以及判断是否是空间拥有者上传
        Long spaceId = pictureUploadRequest == null ? null : pictureUploadRequest.getSpaceId();
        if (spaceId != null) {
            Space space = spaceService.getById(spaceId);
            ThrowUtils.throwIf(space == null, ErrorCode.NO_AUTH_ERROR, "该空间不存在");
//            // 私人上传
//            if (!space.getUserId().equals(loginUser.getId())) {
//                throw new BusinessException(ErrorCode.NO_AUTH_ERROR, "不是空间拥有者，没有权限");
//            }
            // 校验额度
            if (space.getTotalCount() >= space.getMaxCount()) {
                throw new BusinessException(ErrorCode.OPERATION_ERROR, "空间条数不足");
            }
            if (space.getTotalSize() >= space.getMaxSize()) {
                throw new BusinessException(ErrorCode.OPERATION_ERROR, "空间大小不足");
            }
        }
        // 用于判断是新增还是更新图片
        Long pictureId = null;
        if (pictureUploadRequest != null) {
            pictureId = pictureUploadRequest.getId();
        }
        // 如果是更新图片，需要校验图片是否存在
        Picture oldPicture = null;
        if (pictureId != null) {
            oldPicture = this.getById(pictureId);
            ThrowUtils.throwIf(oldPicture == null, ErrorCode.NOT_FOUND_ERROR);
            // 仅限本人或管理员编辑
//            if (oldPicture.getUserId().equals(pictureId) && !userService.isAdmin(loginUser)) {
//                throw new BusinessException(ErrorCode.NO_AUTH_ERROR);
//            }
            // 更新图片：校验上传空间与图片空间是否一致
            if (spaceId == null) {
                // 没有上传spaceId,复用旧图
                if (oldPicture.getSpaceId() != null) {
                    spaceId = oldPicture.getSpaceId();
                }
            } else// 上传了spaceId
            {
                if (ObjUtil.notEqual(spaceId, oldPicture.getSpaceId())) {
                    throw new BusinessException(ErrorCode.PARAMS_ERROR, "空间 id 不一致");
                }
            }
        }
        // 上传图片，得到信息
        // 按照用户 id 和 空间id 划分目录
        String uploadPathPrefix = null;
        if (spaceId != null) {
            // 私人空间上传，上传地址添加spaceId
            uploadPathPrefix = String.format("space/%s", spaceId);
        } else {
            uploadPathPrefix = String.format("picture/%s", loginUser.getId());
        }
        PictureUploadTemplate pictureUploadTemplate = filePictureUpload;
        if (inputSource instanceof String) {
            pictureUploadTemplate = urlPictureUpload;
        }
        UploadPictureResult uploadPictureResult = pictureUploadTemplate.uploadPicture(inputSource, uploadPathPrefix);

        Picture duplicate = this.lambdaQuery()
                .eq(Picture::getOwnerUserId, loginUser.getId())
                .eq(Picture::getPicHash, uploadPictureResult.getPicHash())
                .ne(pictureId != null, Picture::getId, pictureId)
                .isNull(Picture::getDeletedAt)
                .one();
        if (duplicate != null) {
            cleanupUploadedObjects(uploadPictureResult);
            return PictureVO.objToVo(duplicate);
        }

        // 设置要入库的图片信息
        Picture picture = new Picture();
        // 补充设置空间Id
        picture.setSpaceId(spaceId);
        picture.setUrl(uploadPictureResult.getUrl());
        picture.setThumbnailUrl(uploadPictureResult.getThumbnailUrl());
        // 设置图片名称
        String picName = uploadPictureResult.getPicName();
        // 检查是否请求中含有名称
        if (pictureUploadRequest != null && StrUtil.isNotBlank(pictureUploadRequest.getPicName())) {
            picName = pictureUploadRequest.getPicName();
        }
        picture.setName(picName);
        picture.setPicSize(uploadPictureResult.getPicSize());
        picture.setPicWidth(uploadPictureResult.getPicWidth());
        picture.setPicHeight(uploadPictureResult.getPicHeight());
        picture.setPicScale(uploadPictureResult.getPicScale());
        picture.setPicFormat(uploadPictureResult.getPicFormat());
        picture.setPicColor(uploadPictureResult.getPicColor());
        picture.setUserId(loginUser.getId());
        picture.setOwnerUserId(loginUser.getId());
        picture.setObjectKey(uploadPictureResult.getObjectKey());
        picture.setThumbnailObjectKey(uploadPictureResult.getThumbnailObjectKey());
        picture.setPicHash(uploadPictureResult.getPicHash());
        picture.setSourceType(inputSource instanceof String ? "URL_IMPORT" : "UPLOAD");
        picture.setStorageLocation("MAIN");
        picture.setVisibility("PRIVATE");
        picture.setReviewState("NOT_SUBMITTED");
        // 补充审核信息
        this.fillReviewParams(picture, loginUser);
        // 如果 pictureId 不为空，表示更新，否则是新增
        if (pictureId != null) {
            // 如果是更新，需要补充 id 和编辑时间
            picture.setId(pictureId);
            picture.setEditTime(new Date());
        }
        // 开启事务：操作两张表：picture和space
        Long finalSpaceId = spaceId;
        try {
            boolean isNewPicture = pictureId == null;
            transactionTemplate.execute(status -> {
                boolean result = this.saveOrUpdate(picture);
                ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR, "图片上传失败");
                if (finalSpaceId != null && isNewPicture) {
                    boolean update = spaceService.lambdaUpdate()
                            .eq(Space::getId, finalSpaceId)
                            .setSql("total_size = total_size + " + picture.getPicSize())
                            .setSql("total_count = total_count + 1")
                            .setSql("total_size_bytes = total_size_bytes + " + picture.getPicSize())
                            .setSql("total_picture_count = total_picture_count + 1")
                            .update();
                    ThrowUtils.throwIf(!update, ErrorCode.OPERATION_ERROR, "额度更新失败");
                }
                return picture;
            });
        } catch (RuntimeException e) {
            cleanupUploadedObjects(uploadPictureResult);
            throw e;
        }
        if (oldPicture != null) {
            this.clearPicture(oldPicture);
        }
        return PictureVO.objToVo(picture);
    }

    @Override
    public QueryWrapper<Picture> getQueryWrapper(PictureQueryRequest pictureQueryRequest) {
        QueryWrapper<Picture> queryWrapper = new QueryWrapper<>();
        if (pictureQueryRequest == null) {
            return queryWrapper;
        }
        // 从对象中取值
        // 审核信息
        Integer reviewStatus = pictureQueryRequest.getReviewStatus();
        String reviewMessage = pictureQueryRequest.getReviewMessage();
        Long reviewerId = pictureQueryRequest.getReviewerId();
        // 图片信息
        Long spaceId = pictureQueryRequest.getSpaceId();
        boolean spaceIdIsNull = pictureQueryRequest.isSpaceIdIsNull();

        Long id = pictureQueryRequest.getId();
        String name = pictureQueryRequest.getName();
        String introduction = pictureQueryRequest.getIntroduction();
        String category = pictureQueryRequest.getCategory();
        List<String> tags = pictureQueryRequest.getTags();
        Long picSize = pictureQueryRequest.getPicSize();
        Integer picWidth = pictureQueryRequest.getPicWidth();
        Integer picHeight = pictureQueryRequest.getPicHeight();
        Double picScale = pictureQueryRequest.getPicScale();
        String picFormat = pictureQueryRequest.getPicFormat();
        String searchText = pictureQueryRequest.getSearchText();
        Long userId = pictureQueryRequest.getUserId();

        Date startDate = pictureQueryRequest.getStartDate();
        Date endDate = pictureQueryRequest.getEndDate();

        String sortField = pictureQueryRequest.getSortField();
        String sortOrder = pictureQueryRequest.getSortOrder();
        // 从多字段中搜索
        if (StrUtil.isNotBlank(searchText)) {
            // 需要拼接查询条件
            queryWrapper.and(qw -> qw.like("name", searchText)
                    .or()
                    .like("introduction", searchText)
            );
        }
        // 审核信息
        queryWrapper.eq(ObjUtil.isNotEmpty(reviewStatus), "legacy_review_status", reviewStatus);
        queryWrapper.like(StrUtil.isNotBlank(reviewMessage), "review_message", reviewMessage);
        queryWrapper.eq(ObjUtil.isNotEmpty(reviewerId), "reviewer_id", reviewerId);
        // 图片信息
        queryWrapper.eq(ObjUtil.isNotEmpty(spaceId), "space_id", spaceId);
        queryWrapper.isNull(spaceIdIsNull, "space_id");

        queryWrapper.eq(ObjUtil.isNotEmpty(id), "id", id);
        queryWrapper.eq(ObjUtil.isNotEmpty(userId), "user_id", userId);
        queryWrapper.like(StrUtil.isNotBlank(name), "name", name);
        queryWrapper.like(StrUtil.isNotBlank(introduction), "introduction", introduction);
        queryWrapper.like(StrUtil.isNotBlank(picFormat), "pic_format", picFormat);
        queryWrapper.eq(StrUtil.isNotBlank(category), "category", category);
        queryWrapper.eq(ObjUtil.isNotEmpty(picWidth), "pic_width", picWidth);
        queryWrapper.eq(ObjUtil.isNotEmpty(picHeight), "pic_height", picHeight);
        queryWrapper.eq(ObjUtil.isNotEmpty(picSize), "pic_size", picSize);
        queryWrapper.eq(ObjUtil.isNotEmpty(picScale), "pic_scale", picScale);

        queryWrapper.ge(ObjUtil.isNotEmpty(startDate), "edit_time", startDate);
        queryWrapper.lt(ObjUtil.isNotEmpty(endDate), "edit_time", endDate);


        // JSON 数组查询
        if (CollUtil.isNotEmpty(tags)) {
            for (String tag : tags) {
                queryWrapper.apply("tags @> CAST({0} AS jsonb)", JSONUtil.toJsonStr(List.of(tag)));
            }
        }
        // 排序
        queryWrapper.orderBy(StrUtil.isNotEmpty(sortField), sortOrder.equals("ascend"), StrUtil.toUnderlineCase(sortField));
        return queryWrapper;
    }

    @Override
    public PictureVO getPictureVO(Picture picture, HttpServletRequest request) {
        // 对象转封装类
        PictureVO pictureVO = PictureVO.objToVo(picture);
        // 关联查询用户信息
        Long userId = picture.getUserId();
        if (userId != null && userId > 0) {
            User user = userService.getById(userId);
            UserVO userVO = userService.getUserVO(user);
            pictureVO.setUser(userVO);
        }
        return pictureVO;
    }

/**
 * 将 Page<Picture> 封装为 Page<PictureVO>
 * 需要注意的是 Picture 中的 UserId 需要获取到 User 封装到PictureVO中
 */
    /**
     * 分页获取图片封装
     */
    @Override
    public Page<PictureVO> getPictureVOPage(Page<Picture> picturePage, HttpServletRequest request) {
        List<Picture> pictureList = picturePage.getRecords();
        Page<PictureVO> pictureVOPage = new Page<>(picturePage.getCurrent(), picturePage.getSize(), picturePage.getTotal());
        if (CollUtil.isEmpty(pictureList)) {
            return pictureVOPage;
        }
        // 对象列表 => 封装对象列表
        List<PictureVO> pictureVOList = pictureList.stream().map(PictureVO::objToVo).collect(Collectors.toList());
        // 1. 关联查询用户信息
        Set<Long> userIdSet = pictureList.stream().map(Picture::getUserId).collect(Collectors.toSet());
        Map<Long, List<User>> userIdUserListMap = userService.listByIds(userIdSet).stream()
                .collect(Collectors.groupingBy(User::getId));
        // 2. 填充信息
        pictureVOList.forEach(pictureVO -> {
            Long userId = pictureVO.getUserId();
            User user = null;
            if (userIdUserListMap.containsKey(userId)) {
                user = userIdUserListMap.get(userId).get(0);
            }
            pictureVO.setUser(userService.getUserVO(user));
        });
        pictureVOPage.setRecords(pictureVOList);
        return pictureVOPage;
    }

    @Override
    public void validPicture(Picture picture) {
        ThrowUtils.throwIf(picture == null, ErrorCode.PARAMS_ERROR);
        // 从对象中取值
        Long id = picture.getId();
        String url = picture.getUrl();
        String introduction = picture.getIntroduction();
        // 修改数据时，id 不能为空，有参数则校验
        ThrowUtils.throwIf(ObjUtil.isNull(id), ErrorCode.PARAMS_ERROR, "id 不能为空");
        if (StrUtil.isNotBlank(url)) {
            ThrowUtils.throwIf(url.length() > 1024, ErrorCode.PARAMS_ERROR, "url 过长");
        }
        if (StrUtil.isNotBlank(introduction)) {
            ThrowUtils.throwIf(introduction.length() > 800, ErrorCode.PARAMS_ERROR, "简介过长");
        }
    }

    @Override
    public void doPictureReview(PictureReviewRequest pictureReviewRequest, User loginUser) {
        ThrowUtils.throwIf(pictureReviewRequest == null, ErrorCode.PARAMS_ERROR);
        Long id = pictureReviewRequest.getId();
        Integer reviewStatus = pictureReviewRequest.getReviewStatus();
        PictureReviewStatusEnum reviewStatusEnum = PictureReviewStatusEnum.getEnumByValue(reviewStatus);
        if (id == null || reviewStatusEnum == null || PictureReviewStatusEnum.REVIEWING.equals(reviewStatusEnum)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        // 判断是否存在
        Picture oldPicture = this.getById(id);
        ThrowUtils.throwIf(oldPicture == null, ErrorCode.NOT_FOUND_ERROR);
        // 已是该状态
        if (oldPicture.getReviewStatus().equals(reviewStatus)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "请勿重复审核");
        }
        // 更新审核状态
        Picture updatePicture = new Picture();
        BeanUtils.copyProperties(pictureReviewRequest, updatePicture);
        updatePicture.setReviewerId(loginUser.getId());
        updatePicture.setReviewTime(new Date());
        boolean result = this.updateById(updatePicture);
        ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR);
    }

    /**
     * 填充审核的参数
     *
     * @param picture   图片信息
     * @param loginUser 上传用户信息
     */
    @Override
    public void fillReviewParams(Picture picture, User loginUser) {
        // Every upload starts private and enters review only after an explicit publish request.
        picture.setReviewStatus(PictureReviewStatusEnum.REVIEWING.getValue());
        picture.setReviewState("NOT_SUBMITTED");
        picture.setVisibility("PRIVATE");
        picture.setReviewerId(null);
        picture.setReviewMessage(null);
        picture.setReviewTime(null);
    }

    @Override
    public Integer uploadPictureByBatch(PictureUploadByBatchRequest pictureUploadByBatchRequest, User loginUser) {
        String searchText = pictureUploadByBatchRequest.getSearchText();

        String namePrefix = pictureUploadByBatchRequest.getNamePrefix();
        if (StrUtil.isNotBlank(namePrefix)) {
            namePrefix = pictureUploadByBatchRequest.getSearchText();
        }
        // 格式化数量
        Integer count = pictureUploadByBatchRequest.getCount();
        ThrowUtils.throwIf(count > 30, ErrorCode.PARAMS_ERROR, "最多 30 条");
        // 要抓取的地址
        String fetchUrl = String.format("https://cn.bing.com/images/async?q=%s&mmasync=1", searchText);
        Document document;
        try {
            document = Jsoup.connect(fetchUrl).get();
        } catch (IOException e) {
            log.error("获取页面失败", e);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "获取页面失败");
        }
        Element div = document.getElementsByClass("dgControl").first();
        if (ObjUtil.isNull(div)) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "获取元素失败");
        }
        Elements imgElementList = div.select("img.mimg");
        int uploadCount = 0;
        for (Element imgElement : imgElementList) {
            String fileUrl = imgElement.attr("src");
            if (StrUtil.isBlank(fileUrl)) {
                log.info("当前链接为空，已跳过: {}", fileUrl);
                continue;
            }
            // 处理图片上传地址，防止出现转义问题
            int questionMarkIndex = fileUrl.indexOf("?");
            if (questionMarkIndex > -1) {
                fileUrl = fileUrl.substring(0, questionMarkIndex);
            }
            // 上传图片
            PictureUploadRequest pictureUploadRequest = new PictureUploadRequest();
            if (StrUtil.isNotBlank(namePrefix)) {
                pictureUploadRequest.setPicName(namePrefix);
            }
            try {
                PictureVO pictureVO = this.uploadPicture(fileUrl, pictureUploadRequest, loginUser);
                log.info("图片上传成功, id = {}", pictureVO.getId());
                uploadCount++;
            } catch (Exception e) {
                log.error("图片上传失败", e);
                continue;
            }
            if (uploadCount >= count) {
                break;
            }
        }
        return uploadCount;
    }

    /**
     * 清理图片
     *
     * @param oldPicture 旧图片
     */
    @Async
    @Override
    public void clearPicture(Picture oldPicture) {
        // 判断该图片是否被多条记录使用
        String objectKey = StrUtil.blankToDefault(oldPicture.getObjectKey(),
                cosManager.resolveObjectKey(oldPicture.getUrl()));
        String thumbnailObjectKey = StrUtil.blankToDefault(oldPicture.getThumbnailObjectKey(),
                cosManager.resolveObjectKey(oldPicture.getThumbnailUrl()));
        Long count = this.lambdaQuery()
                .eq(Picture::getObjectKey, objectKey)
                .count();
        // 有不止一条记录用到了该图片，不进行删除
        if (count > 1) {
            return;
        }
        // 这里的Url不完全等于key,因为url包括了域名，实际上只需要提交key
        cosManager.deleteObject(objectKey);
        if (StrUtil.isNotBlank(thumbnailObjectKey)) {
            cosManager.deleteObject(thumbnailObjectKey);
        }
    }

    private void cleanupUploadedObjects(UploadPictureResult uploadResult) {
        try {
            if (StrUtil.isNotBlank(uploadResult.getObjectKey())) {
                cosManager.deleteObject(uploadResult.getObjectKey());
            }
            if (StrUtil.isNotBlank(uploadResult.getThumbnailObjectKey())) {
                cosManager.deleteObject(uploadResult.getThumbnailObjectKey());
            }
        } catch (Exception cleanupException) {
            log.warn("Failed to compensate uploaded COS objects, objectKey={}",
                    uploadResult.getObjectKey(), cleanupException);
        }
    }


    @Override
    public void checkPictureAuth(User user, Picture picture) {
        Long userId = user.getId();
        Long spaceId = picture.getSpaceId();
        Space space = spaceService.getById(spaceId);
        Long userSpaceId = space.getUserId();

        if (spaceId == null) {
            // 上传为公共空间
            if (!Objects.equals(userSpaceId, userId) && !userService.isAdmin(user)) {
                throw new BusinessException(ErrorCode.NO_AUTH_ERROR);
            }
        } else {
            // 上传为私有空间
            if (!Objects.equals(userSpaceId, userId)) {
                throw new BusinessException(ErrorCode.NO_AUTH_ERROR);
            }
        }
    }

    @Override
    public void deletePicture(long pictureId, User loginUser) {

        ThrowUtils.throwIf(pictureId <= 0, ErrorCode.PARAMS_ERROR);
        ThrowUtils.throwIf(loginUser == null, ErrorCode.NO_AUTH_ERROR);
        // 判断是否存在
        Picture oldPicture = this.getById(pictureId);
        ThrowUtils.throwIf(oldPicture == null, ErrorCode.NOT_FOUND_ERROR);
//        // 校验权限
//        checkPictureAuth(loginUser, oldPicture);
        // 开启事务
        transactionTemplate.execute(status -> {
            // 操作数据库
            boolean result = this.removeById(pictureId);
            ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR);
            // 释放额度
            Long spaceId = oldPicture.getSpaceId();
            if (spaceId != null) {
                boolean update = spaceService.lambdaUpdate()
                        .eq(Space::getId, spaceId)
                        .setSql("total_size = total_size - " + oldPicture.getPicSize())
                        .setSql("total_count = total_count - 1")
                        .update();
                ThrowUtils.throwIf(!update, ErrorCode.OPERATION_ERROR, "额度更新失败");
            }
            return true;
        });
        // 异步清理文件
        this.clearPicture(oldPicture);

    }

    @Override
    public void editPicture(PictureEditRequest pictureEditRequest, User loginUser) {
        // 在此处将实体类和 DTO 进行转换
        Picture picture = new Picture();
        BeanUtils.copyProperties(pictureEditRequest, picture);
        // 注意将 list 转为 string
        picture.setTags(JSONUtil.toJsonStr(pictureEditRequest.getTags()));
        // 设置编辑时间
        picture.setEditTime(new Date());
        // 数据校验
        this.validPicture(picture);
        // 判断是否存在
        long id = pictureEditRequest.getId();
        Picture oldPicture = this.getById(id);
        ThrowUtils.throwIf(oldPicture == null, ErrorCode.NOT_FOUND_ERROR);
//        // 校验权限
//        checkPictureAuth(loginUser, oldPicture);
        // 补充审核参数
        this.fillReviewParams(picture, loginUser);
        // 操作数据库
        boolean result = this.updateById(picture);
        ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR);
    }

    @Override
    public List<PictureVO> searchByColor(String PicColor, Long spaceId, User loginUser) {
        ThrowUtils.throwIf(PicColor == null, ErrorCode.PARAMS_ERROR);
        ThrowUtils.throwIf(spaceId == null, ErrorCode.NO_AUTH_ERROR);
        ThrowUtils.throwIf(loginUser == null, ErrorCode.NO_AUTH_ERROR);

        Space space = spaceService.getById(spaceId);
        ThrowUtils.throwIf(space == null, ErrorCode.NOT_FOUND_ERROR);
        if (!space.getUserId().equals(loginUser.getId())) {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR);
        }

        // 获取该空间下的所有图片列表
        List<Picture> spacePicList = this.lambdaQuery()
                .eq(Picture::getSpaceId, spaceId)
                .isNotNull(Picture::getPicColor)
                .list();
        if (spacePicList.isEmpty()) {
            return Collections.emptyList();
        }

        // 将所有图片的颜色进行评分
        Color targetColor = Color.decode(PicColor);
        List<Picture> sortedPictureList = spacePicList.stream().sorted(Comparator.comparing(picture -> {
                    String picColor = picture.getPicColor();
                    if (picColor == null) {
                        return Double.MAX_VALUE;
                    }
                    Color color = Color.decode(picColor);
                    // calculateSimilarity越大越相似
                    return -ColorSimilarUtils.calculateSimilarity(targetColor, color);
                })).limit(12)
                .collect(Collectors.toList());
        log.info("{}", sortedPictureList);

        return sortedPictureList.stream()
                .map(PictureVO::objToVo)
                .collect(Collectors.toList());
    }

    @Override
    public void pictureEditBatch(PictureEditBatchRequest pictureEditBatchRequest, User loginUser) {
        // 校验参数
        List<Long> pictureIdList = pictureEditBatchRequest.getPictureIdList();
        Long spaceId = pictureEditBatchRequest.getSpaceId();
        ThrowUtils.throwIf(spaceId == null, ErrorCode.NO_AUTH_ERROR);
        ThrowUtils.throwIf(pictureIdList.isEmpty(), ErrorCode.PARAMS_ERROR);
        ThrowUtils.throwIf(loginUser == null, ErrorCode.NO_AUTH_ERROR);
        // 获取更新参数
        List<String> tags = pictureEditBatchRequest.getTags();
        String category = pictureEditBatchRequest.getCategory();
        Space space = spaceService.getById(spaceId);
        ThrowUtils.throwIf(space == null, ErrorCode.NOT_FOUND_ERROR);
        // 校验权限
        if (!loginUser.getId().equals(space.getUserId())) {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR);
        }
        // 根据查询词搜索图片列表
        List<Picture> pictureList = this.lambdaQuery()
                //这里表示查询时只返回 Picture 实体类中的 id 和 spaceId 字段。如果不调用 select() 方法，默认会查询所有字段
                .select(Picture::getId, Picture::getSpaceId)
                //等值条件，即 spaceId 等于某个值
                .eq(Picture::getSpaceId, spaceId)
                //字段值在某个集合中
                .in(Picture::getId, pictureIdList)
                //返回一个符合上述要求的 List<Picture> 类型的列表
                .list();
        log.info("{}", pictureList);
        if (pictureList.isEmpty()) {
            // 没有符合要求的图片
            return;
        }
        // 遍历图片列表，对分类和标签进行更新
        pictureList.forEach(picture -> {
            // 添加了分类和标签就会自动填装
            if (StrUtil.isNotBlank(category)) {
                picture.setCategory(category);
            }
            if (CollUtil.isNotEmpty(tags)) {
                picture.setTags(JSONUtil.toJsonStr(tags));
            }
        });
        log.info("{}", pictureList);

        String nameRule = pictureEditBatchRequest.getNameRule();
        if (StrUtil.isNotBlank(nameRule)) {
            fillPictureWithNameRule(pictureList, nameRule);
        }

        // 将填充的进行批量更新
        boolean result = this.updateBatchById(pictureList);
        ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR, "批量编辑失败");
    }

    @Override
    public CreateOutPaintingTaskResponse createPictureOutPaintingTask(CreatePictureOutPaintingTaskRequest createPictureOutPaintingTaskRequest, User loginUser) {
        // 获取图片信息
        Long pictureId = createPictureOutPaintingTaskRequest.getPictureId();
        Picture picture = Optional.ofNullable(this.getById(pictureId))
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND_ERROR));
//        // 权限校验
//        checkPictureAuth(loginUser, picture);
        // 构造请求参数
        CreateOutPaintingTaskRequest taskRequest = new CreateOutPaintingTaskRequest();
        CreateOutPaintingTaskRequest.Input input = new CreateOutPaintingTaskRequest.Input();
        input.setImageUrl(picture.getUrl());
        taskRequest.setInput(input);
        BeanUtil.copyProperties(createPictureOutPaintingTaskRequest, taskRequest);
        // 创建任务
        return aliYunAiApi.createOutPaintingTask(taskRequest);
    }


    /**
     * nameRule: 格式：图片{序号}
     *
     * @param pictureList
     * @param nameRule
     */
    private void fillPictureWithNameRule(List<Picture> pictureList, String nameRule) {
        if (pictureList.isEmpty()) {
            return;
        }
        long count = 1;
        try {
            for (Picture picture : pictureList) {
                String pictureName = nameRule.replaceAll("\\{序号}", String.valueOf(count++));
                picture.setName(pictureName);
            }
        } catch (Exception e) {
            log.error("名称解析错误", e);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "名称解析错误");
        }
    }
}
