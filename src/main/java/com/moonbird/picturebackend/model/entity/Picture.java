package com.moonbird.picturebackend.model.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.util.Date;

@Data
@TableName(value="core.picture", autoResultMap=true)
public class Picture implements java.io.Serializable {
    private Long resourceVersion;
    @TableId(type=IdType.AUTO)
    private Long id;
    private String name;
    private String introduction;
    private String category;
    @TableField(typeHandler=com.moonbird.picturebackend.config.JsonbStringTypeHandler.class)
    private String tags;
    private Long picSize;
    private Integer picWidth;
    private Integer picHeight;
    private Double picScale;
    private String picFormat;
    private String picColor;
    private Long ownerUserId;
    private Long spaceId;
    private String objectKey;
    private String thumbnailObjectKey;
    private String picHash;
    private String sourceType;
    private String storageLocation;
    private String visibility;
    @TableField("review_status")
    private String reviewState;
    private String moderationState;
    private Long moderatedResourceVersion;
    private String moderationPolicyVersion;
    private Date moderatedAt;
    @TableField(fill=FieldFill.INSERT)
    private Date createdAt;
    @TableField(fill=FieldFill.INSERT_UPDATE)
    private Date updatedAt;
    @TableLogic(value="null",delval="CURRENT_TIMESTAMP")
    private Date deletedAt;

    // Java accessors retained for existing service callers; persistence uses only final contract columns.
    public Long getUserId() { return ownerUserId; }
    public void setUserId(Long value) { ownerUserId=value; }
    public Date getCreateTime() { return createdAt; }
    public void setCreateTime(Date value) { createdAt=value; }
    public Date getUpdateTime() { return updatedAt; }
    public void setUpdateTime(Date value) { updatedAt=value; }
    public Date getEditTime() { return updatedAt; }
    public void setEditTime(Date value) { updatedAt=value; }
    public Integer getIsDelete() { return deletedAt==null ? 0 : 1; }
    public void setIsDelete(Integer value) { deletedAt=value!=null && value==1 ? new Date() : null; }
    @TableField(exist=false) private String reviewMessage;
    @TableField(exist=false) private Long reviewerId;
    @TableField(exist=false) private Date reviewTime;
    public String getUrl() { return id==null ? null : "/api/v1/pictures/"+id+"/content"; }
    public void setUrl(String value) { /* URLs are derived; only object keys are persisted. */ }
    public String getThumbnailUrl() { return id==null ? null : "/api/v1/pictures/"+id+"/thumbnail"; }
    public void setThumbnailUrl(String value) { }
    public Integer getReviewStatus() { return reviewState==null ? null : ("APPROVED".equals(reviewState) ? 1 : "REJECTED".equals(reviewState) ? 2 : 0); }
    public void setReviewStatus(Integer value) { reviewState=value==null ? null : value==1 ? "APPROVED" : value==2 ? "REJECTED" : "PENDING"; }
}
