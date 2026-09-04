package com.moonbird.picturebackend.model.dto.picture;

import lombok.Data;

@Data
public class PictureLifecycleReviewRequest {
    private String decision;
    private String message;
}
