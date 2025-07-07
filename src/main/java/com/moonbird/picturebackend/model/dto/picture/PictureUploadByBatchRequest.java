package com.moonbird.picturebackend.model.dto.picture;

import lombok.Data;

import java.io.Serializable;


@Data
public class PictureUploadByBatchRequest implements Serializable {

    /**
     * 搜索词
     */
    private String searchText;


    /**
     * 抓取数量
     */
    private Integer count = 10;


    /**
     * 图片前缀拼接
     */
    private String namePrefix;

    private static final long serialVersionUID = 1L;

}
