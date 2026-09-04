package com.moonbird.picturebackend.model.vo;

import com.moonbird.picturebackend.model.entity.Picture;
import java.util.List;

public record PictureResourceVO(Long id, String name, String introduction, String category, List<String> tags,
        Long picSize, Integer picWidth, Integer picHeight, String picFormat, Long ownerUserId, Long spaceId,
        String sourceType, String visibility, String reviewStatus, String url) {
    public static PictureResourceVO of(Picture p) {
        return new PictureResourceVO(p.getId(),p.getName(),p.getIntroduction(),p.getCategory(),
                p.getTags()==null?List.of():cn.hutool.json.JSONUtil.toList(p.getTags(),String.class),p.getPicSize(),
                p.getPicWidth(),p.getPicHeight(),p.getPicFormat(),p.getOwnerUserId(),p.getSpaceId(),
                p.getSourceType(),p.getVisibility(),p.getReviewState(),"/api/v1/pictures/"+p.getId()+"/content");
    }
}
