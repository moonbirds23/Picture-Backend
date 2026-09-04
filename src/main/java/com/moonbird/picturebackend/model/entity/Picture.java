package com.moonbird.picturebackend.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.moonbird.picturebackend.config.JsonbStringTypeHandler;

import java.util.Date;

import lombok.Data;

/**
 * 图片
 *
 * @TableName core.picture
 */
@TableName(value = "core.picture", autoResultMap = true)
@Data
public class Picture {
    /**
     * id
     */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /**
     * 图片 url
     */
    private String url;

    /**
     * 图片名称
     */
    private String name;

    /**
     * 简介
     */
    private String introduction;

    /**
     * 分类
     */
    private String category;

    /**
     * 标签（JSON 数组）
     */
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String tags;

    /**
     * 图片体积
     */
    private Long picSize;

    /**
     * 图片宽度
     */
    private Integer picWidth;

    /**
     * 图片高度
     */
    private Integer picHeight;

    /**
     * 图片宽高比例
     */
    private Double picScale;

    /**
     * 图片格式
     */
    private String picFormat;

    /**
     * 创建用户 id
     */
    private Long userId;

    /**
     * 创建时间
     */
    private Date createTime;

    /**
     * 编辑时间
     */
    private Date editTime;

    /**
     * 更新时间
     */
    private Date updateTime;

    /**
     * 是否删除
     */
    @TableLogic
    private Integer isDelete;

    /**
     * 状态：0-待审核; 1-通过; 2-拒绝
     */
    @TableField("legacy_review_status")
    private Integer reviewStatus;

    /**
     * 审核信息
     */
    private String reviewMessage;

    /**
     * 审核人 id
     */
    private Long reviewerId;

    /**
     * 审核时间
     */
    private Date reviewTime;

    /**
     * 缩略图Url
     */
    private String thumbnailUrl;
    /**
     * 空间 id
     */
    private Long spaceId;

    /**
     * 图片颜色主题
     */
    private String picColor;

    /** Stage C lifecycle contract fields. */
    private Long ownerUserId;

    private String objectKey;

    private String thumbnailObjectKey;

    private String picHash;

    private String sourceType;

    private String storageLocation;

    private String visibility;

    @TableField("review_status")
    private String reviewState;

    private Date createdAt;

    private Date updatedAt;

    private Date deletedAt;
}
