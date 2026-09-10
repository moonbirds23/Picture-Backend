package com.moonbird.picturebackend.manager.upload;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;

@Service
public class FilePictureUpload extends PictureUploadTemplate {

    @Resource
    private PictureFileValidator pictureFileValidator;

    @Override
    protected void validPicture(Object inputSource) {
        pictureFileValidator.validate((MultipartFile) inputSource);
    }

    @Override
    protected String getOriginFilename(Object inputSource) {
        MultipartFile multipartFile = (MultipartFile) inputSource;
        return multipartFile.getOriginalFilename();
    }

    @Override
    protected void processFile(Object inputSource, File file) throws Exception {
        MultipartFile multipartFile = (MultipartFile) inputSource;
        multipartFile.transferTo(file);
    }
}
