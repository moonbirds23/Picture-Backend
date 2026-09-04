package com.moonbird.picturebackend.model.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.util.Date;

@Data
@TableName(value="core.space_user", autoResultMap=true)
public class SpaceUser implements java.io.Serializable {
    @TableId(type=IdType.AUTO)
    private Long id;
    private Long spaceId;
    private Long userId;
    private String spaceRole;
    @TableField(fill=FieldFill.INSERT)
    private Date createdAt;
    @TableField(fill=FieldFill.INSERT_UPDATE)
    private Date updatedAt;

    // Java accessors retained for existing service callers; persistence uses only final contract columns.
    public Date getCreateTime() { return createdAt; }
    public void setCreateTime(Date value) { createdAt=value; }
    public Date getUpdateTime() { return updatedAt; }
    public void setUpdateTime(Date value) { updatedAt=value; }
    public void setSpaceRole(String value) { spaceRole=value==null ? null : value.toUpperCase(java.util.Locale.ROOT); }
}
