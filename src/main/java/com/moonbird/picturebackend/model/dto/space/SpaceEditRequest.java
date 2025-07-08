package com.moonbird.picturebackend.model.dto.space;

import lombok.Data;

import java.io.Serializable;

/***
 * 空间编辑请求，用户使用
 * 仅能编辑空间id和名称
 */
@Data
public class SpaceEditRequest implements Serializable {
    /**
     * 空间 id
     */
    private Long id;

    /**
     * 空间名称
     */
    private String spaceName;

    private static final long serialVersionUID = 1L;
}
