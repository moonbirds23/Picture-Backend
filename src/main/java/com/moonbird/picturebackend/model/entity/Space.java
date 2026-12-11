package com.moonbird.picturebackend.model.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.util.Date;

@Data
@TableName(value="core.space", autoResultMap=true)
public class Space implements java.io.Serializable {
    @TableId(type=IdType.AUTO)
    private Long id;
    private Long ownerUserId;
    private String name;
    @TableField("space_type")
    private String spaceKind;
    private Integer spaceLevel;
    private Long maxSizeBytes;
    private Long maxPictureCount;
    private Long totalSizeBytes;
    private Long totalPictureCount;
    private Long version;
    @TableField(fill=FieldFill.INSERT)
    private Date createdAt;
    @TableField(fill=FieldFill.INSERT_UPDATE)
    private Date updatedAt;
    @TableLogic(value="null",delval="CURRENT_TIMESTAMP")
    private Date deletedAt;

    // Java accessors retained for existing service callers; persistence uses only final contract columns.
    public Long getUserId() { return ownerUserId; }
    public void setUserId(Long value) { ownerUserId=value; }
    public String getSpaceName() { return name; }
    public void setSpaceName(String value) { name=value; }
    public Long getMaxSize() { return maxSizeBytes; }
    public void setMaxSize(Long value) { maxSizeBytes=value; }
    public Long getMaxCount() { return maxPictureCount; }
    public void setMaxCount(Long value) { maxPictureCount=value; }
    public Long getTotalSize() { return totalSizeBytes; }
    public void setTotalSize(Long value) { totalSizeBytes=value; }
    public Long getTotalCount() { return totalPictureCount; }
    public void setTotalCount(Long value) { totalPictureCount=value; }
    public Date getCreateTime() { return createdAt; }
    public void setCreateTime(Date value) { createdAt=value; }
    public Date getUpdateTime() { return updatedAt; }
    public void setUpdateTime(Date value) { updatedAt=value; }
    public Date getEditTime() { return updatedAt; }
    public void setEditTime(Date value) { updatedAt=value; }
    public Integer getIsDelete() { return deletedAt==null ? 0 : 1; }
    public void setIsDelete(Integer value) { deletedAt=value!=null && value==1 ? new Date() : null; }
    public Integer getSpaceType() { return spaceKind==null ? null : ("TEAM".equals(spaceKind) ? 1 : 0); }
    public void setSpaceType(Integer value) { spaceKind=value==null ? null : (value==1 ? "TEAM" : "PERSONAL"); }
}
