package com.moonbird.picturebackend.model.vo;

import lombok.Data;

import java.util.List;

/**
 * @author chenyongtian
 * @Desc
 * @Date 2025/5/28 21:19
 **/
@Data
public class PictureTagCategory {
    private List<String> tagList;
    private List<String> CategoryList;

}
