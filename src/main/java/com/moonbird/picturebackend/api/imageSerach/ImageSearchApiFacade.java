package com.moonbird.picturebackend.api.imageSerach;

import com.moonbird.picturebackend.api.imageSerach.model.ImageSearchResult;
import com.moonbird.picturebackend.api.imageSerach.sub.GetImageFirstUrlApi;
import com.moonbird.picturebackend.api.imageSerach.sub.GetImageListApi;
import com.moonbird.picturebackend.api.imageSerach.sub.GetImagePageUrlApi;

import java.util.ArrayList;
import java.util.List;

/**
 * 搜索图片：以图搜图
 */
public class ImageSearchApiFacade {
    public static List<ImageSearchResult> searchImage(String imageUrl) {
        String imagePageUrl = GetImagePageUrlApi.getImagePageUrl(imageUrl);
        String imageFirstUrl = GetImageFirstUrlApi.getImageFirstUrl(imagePageUrl);
        return GetImageListApi.getImageList(imageFirstUrl);
    }

    public static void main(String[] args) {
        List<ImageSearchResult> imageSearchResults = searchImage("https://www.baidu.com/img/flexible/logo/pc/result.png");
        System.out.println(imageSearchResults);
    }
}
