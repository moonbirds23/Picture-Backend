package com.moonbird.picturebackend.model.dto.picture;

import lombok.Data;

import java.io.Serializable;


/**
 * 图片 id(用于修改)
 */
@Data
public class PictureUploadRequest implements Serializable {
    private Long id;
    /**
     * 空间 id
     */
    private Long spaceId;
    /**
     * 图片名称
     */
    private String picName;

    private String fileUrl;

    private static final long serialVersionID = 1L;
}
