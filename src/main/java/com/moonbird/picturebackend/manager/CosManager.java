package com.moonbird.picturebackend.manager;

import lombok.extern.slf4j.Slf4j;
import com.moonbird.picturebackend.config.CosClientConfig;
import com.qcloud.cos.COSClient;
import com.qcloud.cos.model.COSObject;
import com.qcloud.cos.model.GetObjectRequest;
import com.qcloud.cos.model.PutObjectRequest;
import com.qcloud.cos.model.PutObjectResult;
import com.qcloud.cos.model.ciModel.persistence.PicOperations;
import org.springframework.stereotype.Component;

import jakarta.annotation.Resource;
import java.io.File;
import java.util.ArrayList;
import java.util.List;


@Component
@Slf4j
public class CosManager {

    @Resource
    private CosClientConfig config;
    @Resource
    private COSClient cosClient;

    /**
     * 上传对象
     *
     * @param key  唯一键
     * @param file 文件
     */
    public PutObjectResult putObject(String key, File file) {
        // 将配置中的桶名，上传文件的路径和文件信息传入 putObjectRequest
        PutObjectRequest putObjectRequest = new PutObjectRequest(config.getBucket(), key,
                file);
        return cosClient.putObject(putObjectRequest);
    }

    /**
     * 下载对象
     *
     * @param key 唯一键
     */
    public COSObject getObject(String key) {
        GetObjectRequest getObjectRequest = new GetObjectRequest(config.getBucket(), key);
        return cosClient.getObject(getObjectRequest);
    }

    /**
     * 上传图片对象
     * 将定义好的地址和文件上传给客户端，并且设置获取图片基本信息
     *
     * @param key  唯一键
     * @param file 文件
     */
    public PutObjectResult putPictureObject(String key, File file) {
        PutObjectRequest putObjectRequest = new PutObjectRequest(config.getBucket(), key,
                file);
        //对图片进行处理（获取图像基本信息被视为一种处理）
        PicOperations picOperations = new PicOperations();
        // 1.表示返回原图信息
        picOperations.setIsPicInfo(1);
        // 定义规则列表
        List<PicOperations.Rule> rules = new ArrayList<>();

        // Original is canonical; create only one derived thumbnail.
        PicOperations.Rule thumbnailRule = new PicOperations.Rule();
        // Absolute fileid prevents relative owner-prefix duplication in COS.
        thumbnailRule.setFileId("/" + thumbnailKey(key));
        thumbnailRule.setBucket(config.getBucket());
        thumbnailRule.setRule("imageMogr2/thumbnail/128x128>/format/webp");
        rules.add(thumbnailRule);

        // 构造处理参数
        picOperations.setRules(rules);
        putObjectRequest.setPicOperations(picOperations);
        return cosClient.putObject(putObjectRequest);
    }

    /**
     * 删除图片
     *
     * @param key
     */
    public void deleteObject(String key) {
        cosClient.deleteObject(config.getBucket(), key);
    }

    public String thumbnailKey(String originalKey) {
        return normalizeKey(originalKey) + ".thumbnail.webp";
    }

    /** Try every unique key; never let one failure skip the remaining objects. */
    public List<String> cleanupObjects(String... keys) {
        List<String> failed = new ArrayList<>();
        java.util.Set<String> unique = new java.util.LinkedHashSet<>();
        for (String key : keys) {
            if (key != null && !key.isBlank()) {
                unique.add(key);
            }
        }
        for (String key : unique) {
            try {
                deleteObject(key);
            } catch (RuntimeException exception) {
                failed.add(key);
                log.error("COS_CLEANUP_REQUIRED key={} failure={}", key, exception.getClass().getSimpleName());
            }
        }
        return failed;
    }

    public String getObjectUrl(String key) {
        if (key == null || key.isBlank()) {
            return null;
        }
        String host = config.getHost() == null ? "" : config.getHost().replaceAll("/+$", "");
        return host + "/" + normalizeKey(key);
    }

    public String normalizeKey(String key) {
        return key == null ? null : key.replaceFirst("^/+", "");
    }

    public String resolveObjectKey(String keyOrUrl) {
        if (keyOrUrl == null || keyOrUrl.isBlank()) {
            return null;
        }
        String host = config.getHost() == null ? "" : config.getHost().replaceAll("/+$", "");
        if (!host.isBlank() && keyOrUrl.startsWith(host + "/")) {
            return normalizeKey(keyOrUrl.substring(host.length() + 1));
        }
        if (keyOrUrl.contains("://")) {
            return null;
        }
        return normalizeKey(keyOrUrl);
    }

}
