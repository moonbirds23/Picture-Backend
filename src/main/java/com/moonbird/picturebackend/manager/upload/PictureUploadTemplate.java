package com.moonbird.picturebackend.manager.upload;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.date.DateUtil;
import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.NumberUtil;
import cn.hutool.core.util.RandomUtil;
import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.manager.CosManager;
import com.moonbird.picturebackend.model.dto.file.UploadPictureResult;
import com.qcloud.cos.model.PutObjectResult;
import com.qcloud.cos.model.ciModel.persistence.CIObject;
import com.qcloud.cos.model.ciModel.persistence.ImageInfo;
import com.qcloud.cos.model.ciModel.persistence.ProcessResults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.multipart.MultipartFile;

import jakarta.annotation.Resource;
import java.io.File;
import java.io.FileInputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Date;
import java.util.List;

@Slf4j
public abstract class PictureUploadTemplate {

    @Resource
    private CosManager cosManager;

    /**
     * 模板方法 ：定义上传流程
     */
    public final UploadPictureResult uploadPicture(Object inputSource, String uploadPathPrefix) {
        // todo 1.校验图片
        validPicture(inputSource);
        // 图片上传地址
        // uuid 随机生成16位信息
        String uuid = RandomUtil.randomString(16);
        // todo 2.获取文件名称
        String originFilename = getOriginFilename(inputSource);
        // 将日期、uuid、文件名称拼接作为上传后的文件名称
        String uploadFilename = String.format("%s_%s.%s", DateUtil.formatDate(new Date()), uuid,
                FileUtil.getSuffix(originFilename));
        // 将文件路径和该新文件名称进行凭借获得该文件的绝对路径地址
        String uploadPath = String.format("%s/%s", uploadPathPrefix, uploadFilename);
        // 先定义临时空文件
        File file = null;
        try {
            // 创建临时文件
            file = File.createTempFile("picture-upload-", "." + FileUtil.getSuffix(originFilename));
            //todo 3.将该文件替换临时文件
            processFile(inputSource, file);
            // 传入路径地址和文件图片：上传图片
            // 并且分析图片的详细信息
            String picHash = sha256(file);
            PutObjectResult putObjectResult = cosManager.putPictureObject(uploadPath, file);
            // 获取图片基本信息工具 imageInfo
            ImageInfo imageInfo = putObjectResult.getCiUploadResult().getOriginalInfo().getImageInfo();
            // 上传信息获取
            ProcessResults processResults = putObjectResult.getCiUploadResult().getProcessResults();
            List<CIObject> objectList = processResults.getObjectList();
            // 0是压缩图， 1是缩略图
            if (CollUtil.isNotEmpty(objectList) && objectList.size() >= 2) {
                CIObject compressedCiObject = objectList.get(0);
                CIObject thumbailCiObject = objectList.get(1);
                return buildResult(originFilename, compressedCiObject, thumbailCiObject, imageInfo, picHash);
            }
            return buildResult(imageInfo, originFilename, file, uploadPath, picHash);
        } catch (Exception e) {
            log.error("图片上传到对象存储失败", e);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "上传失败");
        } finally {
            this.deleteTempFile(file);
        }
    }

    private UploadPictureResult buildResult(String originFilename, CIObject compressedCiObject, CIObject thumbailCiObject,
                                            ImageInfo imageInfo, String picHash) {
        UploadPictureResult uploadPictureResult = new UploadPictureResult();

        int picWidth = compressedCiObject.getWidth();
        int picHeight = compressedCiObject.getHeight();
        double picScale = NumberUtil.round(picWidth * 1.0 / picHeight, 2).doubleValue();
        // 设置图片基本信息
        uploadPictureResult.setPicName(FileUtil.mainName(originFilename));
        uploadPictureResult.setPicWidth(picWidth);
        uploadPictureResult.setPicHeight(picHeight);
        uploadPictureResult.setPicScale(picScale);
        uploadPictureResult.setPicFormat(compressedCiObject.getFormat());
        uploadPictureResult.setPicSize(compressedCiObject.getSize().longValue());
        String objectKey = cosManager.normalizeKey(compressedCiObject.getKey());
        String thumbnailObjectKey = cosManager.normalizeKey(thumbailCiObject.getKey());
        uploadPictureResult.setObjectKey(objectKey);
        uploadPictureResult.setThumbnailObjectKey(thumbnailObjectKey);
        uploadPictureResult.setUrl(cosManager.getObjectUrl(objectKey));
        uploadPictureResult.setThumbnailUrl(cosManager.getObjectUrl(thumbnailObjectKey));
        uploadPictureResult.setPicHash(picHash);
        uploadPictureResult.setPicColor(imageInfo.getAve());

        // 返回
        return uploadPictureResult;
    }

    /**
     * 校验输入源
     */
    protected abstract void processFile(Object inputSource, File file) throws Exception;

    /**
     * 获取输入源的原始文件名
     */
    protected abstract String getOriginFilename(Object inputSource);

    /**
     * 处理输入源并且生成本地临时文件
     */
    protected abstract void validPicture(Object inputSource);

    /**
     * 封装返回结果
     */
    private UploadPictureResult buildResult(ImageInfo imageInfo, String originFilename, File file, String uploadPath,
                                            String picHash) {

        UploadPictureResult uploadPictureResult = new UploadPictureResult();
        int picWidth = imageInfo.getWidth();
        int picHeight = imageInfo.getHeight();
        double picScale = NumberUtil.round(picWidth * 1.0 / picHeight, 2).doubleValue();
        // 设置图片基本信息
        uploadPictureResult.setPicName(FileUtil.mainName(originFilename));
        uploadPictureResult.setPicWidth(picWidth);
        uploadPictureResult.setPicHeight(picHeight);
        uploadPictureResult.setPicScale(picScale);
        uploadPictureResult.setPicFormat(imageInfo.getFormat());
        uploadPictureResult.setPicSize(FileUtil.size(file));
        String objectKey = cosManager.normalizeKey(uploadPath);
        uploadPictureResult.setObjectKey(objectKey);
        uploadPictureResult.setUrl(cosManager.getObjectUrl(objectKey));
        uploadPictureResult.setPicHash(picHash);
        uploadPictureResult.setPicColor(imageInfo.getAve());

        // 返回
        return uploadPictureResult;
    }

    private String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /**
     * 删除临时文件
     */
    public void deleteTempFile(File file) {
        if (file == null) {
            return;
        }
        boolean deleteResult = file.delete();
        if (!deleteResult) {
            log.error("file delete error, filepath = {}", file.getAbsolutePath());
        }
    }

}
