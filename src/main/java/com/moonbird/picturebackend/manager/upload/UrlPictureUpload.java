package com.moonbird.picturebackend.manager.upload;

import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import org.springframework.stereotype.Service;
import java.io.File;

/** Fail closed until an allowlisted, DNS-pinned, bounded downloader is available. */
@Service
public class UrlPictureUpload extends PictureUploadTemplate {
    @Override
    protected void validPicture(Object inputSource) {
        ThrowUtils.throwIf(true, ErrorCode.FORBIDDEN_ERROR, "URL 导入暂未开放，请下载图片后上传文件");
    }

    @Override
    protected void processFile(Object inputSource, File file) {
        ThrowUtils.throwIf(true, ErrorCode.FORBIDDEN_ERROR, "URL 导入暂未开放");
    }

    @Override
    protected String getOriginFilename(Object inputSource) {
        return "disabled.png";
    }
}
