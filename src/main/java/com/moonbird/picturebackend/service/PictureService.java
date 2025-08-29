package com.moonbird.picturebackend.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.moonbird.picturebackend.api.aliyunai.model.CreateOutPaintingTaskRequest;
import com.moonbird.picturebackend.api.aliyunai.model.CreateOutPaintingTaskResponse;
import com.moonbird.picturebackend.model.dto.picture.*;
import com.moonbird.picturebackend.model.entity.Picture;
import com.baomidou.mybatisplus.extension.service.IService;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.model.vo.PictureVO;

import javax.servlet.http.HttpServletRequest;
import java.util.List;

/**
 * @author 17153
 * @description 针对表【picture(图片)】的数据库操作Service
 * @createDate 2025-05-26 16:11:50
 */
public interface PictureService extends IService<Picture> {
    /**
     * 上传图片
     * 1.新增图片
     * 2.更新图片
     *
     * @param pictureUploadRequest 图片上传请求
     * @param loginUser            登录用户
     * @return
     */
    PictureVO uploadPicture(Object inputSource,
                            PictureUploadRequest pictureUploadRequest,
                            User loginUser);

    /**
     * 构造 QueryRequest 对象,将查询体封装为条件查询的 QueryWrapper<Picture> 格式
     *
     * @param pictureQueryRequest 查询对象
     * @return 条件查询对象
     */
    public QueryWrapper<Picture> getQueryWrapper(PictureQueryRequest pictureQueryRequest);

    /**
     * picture 信息 转化 pictureVO
     * 单条
     *
     * @param picture            图片信息
     * @param httpServletRequest
     * @return
     */
    public PictureVO getPictureVO(Picture picture, HttpServletRequest httpServletRequest);

    /**
     * picture 信息 转化 pictureVO
     * 列表
     * 用于分页查询
     *
     * @param picturePage        图片信息
     * @param httpServletRequest
     * @return
     */
    public Page<PictureVO> getPictureVOPage(Page<Picture> picturePage, HttpServletRequest httpServletRequest);

    /**
     * 图片校验
     *
     * @param picture 图片信息
     */
    public void validPicture(Picture picture);

    /**
     * 图片审核
     *
     * @param pictureReviewRequest 审核内容
     * @param loginUser            审核人员
     */
    public void doPictureReview(PictureReviewRequest pictureReviewRequest, User loginUser);


    /**
     * 上传图片审核前数据填写
     * 管理员：自动过审（审核人，审核信息，审核时间，审核状态）
     * 用户：待审核（审核状态）
     *
     * @param picture   图片信息
     * @param loginUser 上传用户信息
     */
    public void fillReviewParams(Picture picture, User loginUser);


    Integer uploadPictureByBatch(PictureUploadByBatchRequest pictureUploadByBatchRequest, User loginUser);


    public void clearPicture(Picture oldPicture);

    /**
     * 对图片的修改和删除权限校验
     * 已使用StpKit权限校验覆盖
     * 不再使用该方法
     *
     * @param user
     * @param picture
     */
    public void checkPictureAuth(User user, Picture picture);

    /**
     * 删除图片
     */
    void deletePicture(long pictureId, User loginUser);

    /**
     * 编辑图片
     */
    void editPicture(PictureEditRequest pictureEditRequest, User loginUser);

    /**
     * 根据颜色搜图
     *
     * @param PicColor
     * @param spaceId
     * @param loginUser
     * @return
     */
    public List<PictureVO> searchByColor(String PicColor, Long spaceId, User loginUser);


    /**
     * 批量修改图片
     */
    public void pictureEditBatch(PictureEditBatchRequest pictureEditBatchRequest, User loginUser);

    /**
     * 创建扩图任务
     *
     * @param createPictureOutPaintingTaskRequest
     * @param loginUser
     * @return
     */
    CreateOutPaintingTaskResponse createPictureOutPaintingTask(CreatePictureOutPaintingTaskRequest createPictureOutPaintingTaskRequest, User loginUser);
}
