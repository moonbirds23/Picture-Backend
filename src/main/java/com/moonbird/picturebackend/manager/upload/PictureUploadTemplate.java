package com.moonbird.picturebackend.manager.upload;

import cn.hutool.core.io.FileUtil;
import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import com.moonbird.picturebackend.manager.CosManager;
import com.moonbird.picturebackend.model.dto.file.UploadPictureResult;
import com.moonbird.picturebackend.service.ObjectCleanupService;
import com.qcloud.cos.model.PutObjectResult;
import com.qcloud.cos.model.ciModel.persistence.CIObject;
import com.qcloud.cos.model.ciModel.persistence.ImageInfo;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.File;
import java.io.FileInputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Slf4j
public abstract class PictureUploadTemplate {
    @Resource
    private CosManager cosManager;

    @Autowired(required = false)
    private ObjectCleanupService objectCleanupService;

    public final UploadPictureResult uploadPicture(Object inputSource, String uploadPathPrefix) {
        validPicture(inputSource);
        String originFilename = getOriginFilename(inputSource);
        String uploadPath = uploadPathPrefix + "/" + UUID.randomUUID() + "." + FileUtil.getSuffix(originFilename);
        String thumbnailKey = cosManager.thumbnailKey(uploadPath);
        File file = null;
        boolean uploadAttempted = false;
        try {
            file = File.createTempFile("picture-upload-", ".tmp");
            processFile(inputSource, file);
            ThrowUtils.throwIf(file.length() == 0,
                    ErrorCode.PARAMS_ERROR, "图片文件不能为空");
            String picHash = sha256(file);
            uploadAttempted = true;
            PutObjectResult response = cosManager.putPictureObject(uploadPath, file);
            ThrowUtils.throwIf(response == null || response.getCiUploadResult() == null
                    || response.getCiUploadResult().getOriginalInfo() == null,
                    ErrorCode.OPERATION_ERROR, "对象存储未返回图片信息");
            ImageInfo info = response.getCiUploadResult().getOriginalInfo().getImageInfo();
            ThrowUtils.throwIf(info == null || info.getWidth() <= 0 || info.getHeight() <= 0,
                    ErrorCode.PARAMS_ERROR, "图片内容无法解析");
            var processed = response.getCiUploadResult().getProcessResults();
            List<CIObject> objects = processed == null ? null : processed.getObjectList();
            boolean hasThumbnail = objects != null && objects.stream()
                    .anyMatch(object -> thumbnailKey.equals(cosManager.normalizeKey(object.getKey())));
            ThrowUtils.throwIf(!hasThumbnail, ErrorCode.OPERATION_ERROR, "缩略图处理失败");

            UploadPictureResult result = new UploadPictureResult();
            result.setObjectKey(uploadPath);
            result.setThumbnailObjectKey(thumbnailKey);
            result.setUrl(cosManager.getObjectUrl(uploadPath));
            result.setThumbnailUrl(cosManager.getObjectUrl(thumbnailKey));
            result.setPicName(FileUtil.mainName(originFilename));
            result.setPicHash(picHash);
            result.setPicWidth(info.getWidth());
            result.setPicHeight(info.getHeight());
            result.setPicScale(Math.round(info.getWidth() * 100D / info.getHeight()) / 100D);
            result.setPicSize(file.length());
            result.setPicFormat(info.getFormat());
            result.setPicColor(info.getAve());
            return result;
        } catch (Exception exception) {
            // A timed-out PUT may have succeeded remotely: compensate all known keys,
            // persisting any failed deletes to the durable cleanup queue.
            if (uploadAttempted) {
                List<String> failed = cosManager.cleanupObjects(uploadPath, thumbnailKey);
                if (objectCleanupService != null && !failed.isEmpty()) {
                    objectCleanupService.enqueueRequiresNew("UPLOAD_ABORT", failed);
                }
            }
            if (exception instanceof BusinessException businessException) {
                throw businessException;
            }
            log.warn("图片上传失败，异常类型={}", exception.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "图片上传失败，请重试");
        } finally {
            deleteTempFile(file);
        }
    }

    protected abstract void processFile(Object inputSource, File file) throws Exception;
    protected abstract String getOriginFilename(Object inputSource);
    protected abstract void validPicture(Object inputSource);

    private String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    public void deleteTempFile(File file) {
        if (file != null && !file.delete()) {
            log.warn("临时图片清理失败: {}", file.getAbsolutePath());
        }
    }
}
