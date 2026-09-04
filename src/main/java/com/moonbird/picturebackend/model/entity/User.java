package com.moonbird.picturebackend.model.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.util.Date;

@Data
@TableName(value="core.app_user", autoResultMap=true)
public class User implements java.io.Serializable {
    @TableId(type=IdType.AUTO)
    private Long id;
    private String userAccount;
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String passwordHash;
    private String displayName;
    private String avatarObjectKey;
    private String profile;
    private String role;
    private String status;
    private Long authVersion;
    @TableField(fill=FieldFill.INSERT)
    private Date createdAt;
    @TableField(fill=FieldFill.INSERT_UPDATE)
    private Date updatedAt;
    @TableLogic(value="null",delval="CURRENT_TIMESTAMP")
    private Date deletedAt;

    // Java accessors retained for existing service callers; persistence uses only final contract columns.
    @com.fasterxml.jackson.annotation.JsonIgnore
    public String getUserPassword() { return passwordHash; }
    public void setUserPassword(String value) { passwordHash=value; }
    public String getUserName() { return displayName; }
    public void setUserName(String value) { displayName=value; }
    public String getUserAvatar() { return avatarObjectKey; }
    public void setUserAvatar(String value) { avatarObjectKey=value; }
    public String getUserProfile() { return profile; }
    public void setUserProfile(String value) { profile=value; }
    public Date getCreateTime() { return createdAt; }
    public void setCreateTime(Date value) { createdAt=value; }
    public Date getUpdateTime() { return updatedAt; }
    public void setUpdateTime(Date value) { updatedAt=value; }
    public Date getEditTime() { return updatedAt; }
    public void setEditTime(Date value) { updatedAt=value; }
    public Integer getIsDelete() { return deletedAt==null ? 0 : 1; }
    public void setIsDelete(Integer value) { deletedAt=value!=null && value==1 ? new Date() : null; }
    public String getUserRole() { return role==null ? null : role.toLowerCase(java.util.Locale.ROOT); }
    public void setUserRole(String value) { role=value==null ? null : value.toUpperCase(java.util.Locale.ROOT); }
}
