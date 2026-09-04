package com.moonbird.picturebackend.model.dto.picture;

import lombok.Data;

import java.io.Serializable;

@Data
public class SearchPictureRequest implements Serializable {

    private Long imageId;

    private static final long serialVersionUID = 1L;
}
