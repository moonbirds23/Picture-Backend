package com.moonbird.picturebackend.common;

import lombok.Data;

import java.io.Serializable;

/**
 * 接收删除数据的id作为参数
 */
@Data
public class DeleteRequest implements Serializable {
    /**
     * id
     */
    private Long id;

    private static final long serialVersionUID = 1L;
}
