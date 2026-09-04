package com.moonbird.picturebackend.manager;

import cn.hutool.core.io.FileUtil;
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

        // 定义规则1：压缩图片
        String webpKey = FileUtil.mainName(key) + ".webp";
        PicOperations.Rule compressRule = new PicOperations.Rule();
        compressRule.setBucket(config.getBucket());
        compressRule.setRule("imageMogr2/format/webp");
        compressRule.setFileId(webpKey);
        rules.add(compressRule);

        // 定义规则2：缩略图片
        PicOperations.Rule thumbnailRule = new PicOperations.Rule();
        String thumbnailKey = FileUtil.mainName(key) + "thumbnail." + FileUtil.getSuffix(key);
        thumbnailRule.setFileId(thumbnailKey);
        thumbnailRule.setBucket(config.getBucket());
        thumbnailRule.setRule(String.format("imageMogr2/thumbnail/%sx%s>", 128, 128));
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
        return normalizeKey(keyOrUrl);
    }

}
