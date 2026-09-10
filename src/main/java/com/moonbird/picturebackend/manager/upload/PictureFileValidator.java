package com.moonbird.picturebackend.manager.upload;

import cn.hutool.core.io.FileUtil;
import com.moonbird.picturebackend.config.PictureUploadProperties;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Map;

/** Validates declared metadata and file signatures before bytes reach object storage. */
@Component
@RequiredArgsConstructor
public class PictureFileValidator {

    private static final Map<String, String> EXTENSION_MIME = Map.of(
            "jpg", "image/jpeg",
            "jpeg", "image/jpeg",
            "png", "image/png",
            "webp", "image/webp");

    private final PictureUploadProperties properties;

    public void validate(MultipartFile file) {
        ThrowUtils.throwIf(file == null || file.isEmpty(), ErrorCode.PARAMS_ERROR, "图片文件不能为空");
        ThrowUtils.throwIf(file.getSize() > properties.getMaxImageSize().toBytes(), ErrorCode.PARAMS_ERROR,
                "图片大小不能超过 " + properties.getMaxImageSize().toMegabytes() + "MB");

        String filename = file.getOriginalFilename();
        String extension = filename == null ? "" : FileUtil.getSuffix(filename).toLowerCase(Locale.ROOT);
        String expectedMime = EXTENSION_MIME.get(extension);
        ThrowUtils.throwIf(expectedMime == null, ErrorCode.PARAMS_ERROR, "仅支持 JPEG、PNG、WebP 图片");

        String declaredMime = normalizeMime(file.getContentType());
        ThrowUtils.throwIf(!properties.getAllowedMimeTypes().contains(declaredMime)
                        || !expectedMime.equals(declaredMime),
                ErrorCode.PARAMS_ERROR, "图片扩展名与 MIME 类型不一致");

        String detectedMime = detectSignature(file);
        ThrowUtils.throwIf(!expectedMime.equals(detectedMime), ErrorCode.PARAMS_ERROR,
                "图片内容与声明格式不一致");
    }

    private String detectSignature(MultipartFile file) {
        byte[] header = new byte[12];
        int length;
        try (InputStream input = file.getInputStream()) {
            length = input.readNBytes(header, 0, header.length);
        } catch (IOException exception) {
            throw new com.moonbird.picturebackend.exception.BusinessException(
                    ErrorCode.PARAMS_ERROR, "无法读取图片内容");
        }
        if (length >= 3 && (header[0] & 0xff) == 0xff && (header[1] & 0xff) == 0xd8
                && (header[2] & 0xff) == 0xff) {
            return "image/jpeg";
        }
        if (length >= 8 && (header[0] & 0xff) == 0x89 && header[1] == 'P' && header[2] == 'N'
                && header[3] == 'G' && header[4] == 0x0d && header[5] == 0x0a
                && header[6] == 0x1a && header[7] == 0x0a) {
            return "image/png";
        }
        if (length >= 12 && header[0] == 'R' && header[1] == 'I' && header[2] == 'F'
                && header[3] == 'F' && header[8] == 'W' && header[9] == 'E'
                && header[10] == 'B' && header[11] == 'P') {
            return "image/webp";
        }
        return "";
    }

    private String normalizeMime(String value) {
        if (value == null) return "";
        int separator = value.indexOf(';');
        return (separator < 0 ? value : value.substring(0, separator)).trim().toLowerCase(Locale.ROOT);
    }
}
