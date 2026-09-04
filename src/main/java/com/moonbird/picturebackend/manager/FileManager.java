package com.moonbird.picturebackend.manager;

import cn.hutool.core.date.DateUtil;
import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.NumberUtil;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.http.HttpResponse;
import cn.hutool.http.HttpStatus;
import cn.hutool.http.HttpUtil;
import cn.hutool.http.Method;
import com.moonbird.picturebackend.config.CosClientConfig;
import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import com.moonbird.picturebackend.model.dto.file.UploadPictureResult;
import com.qcloud.cos.model.PutObjectResult;
import com.qcloud.cos.model.ciModel.persistence.ImageInfo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import java.io.File;
import java.net.MalformedURLException;
import java.net.URL;
import java.util.Arrays;
import java.util.Date;
import java.util.List;

/**
 * 代码的优化：
 * 两种不同的上传文件的方式：文件上传和URL上传
 * 其中方法流程完全一致，并且大多数的代码是相同的
 * 此时，可以使用设计模式——模板方法模式对代码进行优化
 * 模板方法是行为型设计模式：
 * 通过定义一个抽象类模板类，提供通用的业务流程处理逻辑，并将不同的部分定义为抽象方法
 * 其中：上传文件的流程为：
 * 1. 校验文件
 * 2. 获取上传地址
 * 3，获取本地临时文件
 * 4. 上传到对象存储
 * 5，封装解析得到的图片信息
 * 6. 清理临时文件
 **/

/**
 * 文件服务
 *
 * @deprecated 已废弃，改为使用 upload 包的模板方法优化
 */
@Deprecated
@Service
@Slf4j
public class FileManager {

    @Resource
    private CosClientConfig cosClientConfig;
    @Resource
    private CosManager cosManager;
    @Resource
    private HttpServletResponse httpServletResponse;

    /**
     * 上传图片
     * 传入在服务器下载的文件夹地址与文件
     * 1.上传图片 2.返回图片信息
     * 主要流程：
     * 1.将传入的文件夹地址和自定义的地址进行拼接为新路径地址：/public/日期 + uuid + 文件名称
     * 2.在本机创建空文件，并将传入文件与之替换，随后调用cosManager的上传图片功能，将图片上传并返回图片信息
     * 3.将图片信息进行基本封装（后续还需要在Service层进行进一步封装，因为这里只是写的通用代码）
     *
     * @param multipartFile    文件
     * @param uploadPathPrefix 上传路径前缀
     * @return
     */
    public UploadPictureResult uploadPicture(MultipartFile multipartFile, String uploadPathPrefix) {
        // 校验图片
        validPicture(multipartFile);
        // 图片上传地址
        // uuid 随机生成16位信息
        String uuid = RandomUtil.randomString(16);
        // 获取文件名称
        String originFilename = multipartFile.getOriginalFilename();
        // 将日期、uuid、文件名称拼接作为上传后的文件名称
        String uploadFilename = String.format("%s_%s.%s", DateUtil.formatDate(new Date()), uuid,
                FileUtil.getSuffix(originFilename));
        // 将文件路径和该新文件名称进行凭借获得该文件的绝对路径地址
        String uploadPath = String.format("/%s/%s", uploadPathPrefix, uploadFilename);
        // 先定义临时空文件
        File file = null;
        try {
            // 创建临时文件
            file = File.createTempFile(uploadPath, null);
            // 将该文件替换临时文件
            multipartFile.transferTo(file);
            // 传入路径地址和文件图片：上传图片
            // 并且分析图片的详细信息
            PutObjectResult putObjectResult = cosManager.putPictureObject(uploadPath, file);
            // 获取图片基本信息工具 imageInfo
            ImageInfo imageInfo = putObjectResult.getCiUploadResult().getOriginalInfo().getImageInfo();
            // 封装返回结果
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
            uploadPictureResult.setUrl(cosClientConfig.getHost() + "/" + uploadPath);
            // 返回
            return uploadPictureResult;
        } catch (Exception e) {
            log.error("图片上传到对象存储失败", e);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "上传失败");
        } finally {
            this.deleteTempFile(file);
        }
    }

    /**
     * 校验文件
     *
     * @param multipartFile multipart 文件
     */
    public void validPicture(MultipartFile multipartFile) {
        ThrowUtils.throwIf(multipartFile == null, ErrorCode.PARAMS_ERROR, "文件不能为空");
        // 1. 校验文件大小
        long fileSize = multipartFile.getSize();
        final long ONE_M = 1024 * 1024L;
        ThrowUtils.throwIf(fileSize > 2 * ONE_M, ErrorCode.PARAMS_ERROR, "文件大小不能超过 2M");
        // 2. 校验文件后缀
        String fileSuffix = FileUtil.getSuffix(multipartFile.getOriginalFilename());
        // 允许上传的文件后缀
        final List<String> ALLOW_FORMAT_LIST = Arrays.asList("jpeg", "jpg", "png", "webp");
        ThrowUtils.throwIf(!ALLOW_FORMAT_LIST.contains(fileSuffix), ErrorCode.PARAMS_ERROR, "文件类型错误");
    }

    /**
     * 删除临时文件
     */
    public void deleteTempFile(File file) {
        if (file == null) {
            return;
        }
        // 删除临时文件
        boolean deleteResult = file.delete();
        if (!deleteResult) {
            log.error("file delete error, filepath = {}", file.getAbsolutePath());
        }
    }

    // Head请求
    // 将校验的图片上传到对象存储中，生成存储的url
    // 之后的流程复用从本地上传图片的流程

    /***
     * 通过URL进行上传文件
     * @param fileUrl 文件URL
     * @param uploadPathPrefix 上传路径
     * @return jieguo
     */
    public UploadPictureResult uploadPictureByUrl(String fileUrl, String uploadPathPrefix) {
        // 1.校验图片
        // 如果不支持HEAD请求，不一定该文件不存在，因此不会进入异常，只是正常的返回
        // todo 根据url校验流程
        validPicture(fileUrl);

        // 2.图片上传地址
        // uuid 随机生成16位信息
        String uuid = RandomUtil.randomString(16);
        // 3.获取文件名称
        String originFilename = FileUtil.mainName(fileUrl);
        // 4.将日期、uuid、文件名称拼接作为上传后的文件名称
        String uploadFilename = String.format("%s_%s.%s", DateUtil.formatDate(new Date()), uuid,
                FileUtil.getSuffix(originFilename));
        // 5.将文件路径和该新文件名称进行拼接获得该文件的绝对路径地址
        String uploadPath = String.format("/%s/%s", uploadPathPrefix, uploadFilename);
        // 先定义临时空文件
        File file = null;
        try {
            // 创建临时文件
            file = File.createTempFile(uploadPath, null);
            // todo
            HttpUtil.downloadFile(fileUrl, file);
            // 将该文件替换临时文件
            // 传入路径地址和文件图片：上传图片
            // 并且分析图片的详细信息
            PutObjectResult putObjectResult = cosManager.putPictureObject(uploadPath, file);
            // 获取图片基本信息工具 imageInfo
            ImageInfo imageInfo = putObjectResult.getCiUploadResult().getOriginalInfo().getImageInfo();
            // 封装返回结果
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
            uploadPictureResult.setUrl(cosClientConfig.getHost() + "/" + uploadPath);
            // 返回
            return uploadPictureResult;
        } catch (Exception e) {
            log.error("图片上传到对象存储失败", e);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "上传失败");
        } finally {
            this.deleteTempFile(file);
        }
    }

    /**
     * 根据url去校验
     *
     * @param fileUrl url
     */
    private void validPicture(String fileUrl) {
        // 1. 校验非空
        ThrowUtils.throwIf(StrUtil.isBlankIfStr(fileUrl), ErrorCode.PARAMS_ERROR, "文件地址为空");

        // 2. 校验 URL 格式
        try {
            // new 一个URL进行校验
            new URL(fileUrl);
        } catch (MalformedURLException e) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "文件地址格式不正确");
        }

        // 3. 校验 URL 的协议
        ThrowUtils.throwIf(!(fileUrl.startsWith("http://") || fileUrl.startsWith("https://")),
                ErrorCode.PARAMS_ERROR, "仅支持 HTTP 或 HTTPS 协议的文件地址");

        // 4. 发送 HEAD 请求验证文件是否存在
        HttpResponse response = null;
        try {
            response = HttpUtil.createRequest(Method.HEAD, fileUrl).execute();
            // 没有正常返回，无需执行其他判断
            if (response.getStatus() != HttpStatus.HTTP_OK) {
                return;
            }
            // 正常返回
            // 5. 校验文件类型
            String contentType = response.header("Content-Type");
            if (StrUtil.isBlank(contentType)) {
                final List<String> ALLOW_CONTENT_TYPE = Arrays.asList("image/jpeg", "image/png", "image/webp");
                ThrowUtils.throwIf(!ALLOW_CONTENT_TYPE.contains(contentType.toLowerCase()),
                        ErrorCode.PARAMS_ERROR, "文件类型错误");
            }
            // 6. 校验文件大小
            String contentLengthStr = response.header("Content-Length");
            if (StrUtil.isBlank(contentLengthStr)) {
                try {
                    long contentLength = Long.parseLong(contentLengthStr);
                    final long TWO_MB = 2 * 1024 * 1024;
                    ThrowUtils.throwIf(contentLength > TWO_MB, ErrorCode.PARAMS_ERROR, "文件大小不能超过 2M");
                } catch (NumberFormatException e) {
                    throw new BusinessException(ErrorCode.PARAMS_ERROR, "文件大小格式错误");
                }
            }
        } finally {
            if (response != null) {
                response.close();
            }
        }
    }
}
