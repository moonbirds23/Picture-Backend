package com.moonbird.picturebackend.api.imageSerach.sub;

import cn.hutool.core.util.URLUtil;
import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import cn.hutool.http.HttpStatus;
import cn.hutool.json.JSONUtil;
import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

@Slf4j
public class GetImagePageUrlApi {

    private static final String ACS_TOKEN_ENV = "BAIDU_IMAGE_SEARCH_ACS_TOKEN";

    /**
     * 获取图片页面地址。
     *
     * @param imageUrl 图片地址
     * @return 搜索结果页面地址
     */
    public static String getImagePageUrl(String imageUrl) {
        String acsToken = System.getenv(ACS_TOKEN_ENV);
        if (acsToken == null || acsToken.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "未配置百度以图搜图访问令牌");
        }

        Map<String, Object> formData = new HashMap<>();
        formData.put("image", imageUrl);
        formData.put("tn", "pc");
        formData.put("from", "pc");
        formData.put("image_source", "PC_UPLOAD_URL");

        long uptime = System.currentTimeMillis();
        String url = "https://graph.baidu.com/upload?uptime=" + uptime;

        try (HttpResponse response = HttpRequest.post(url)
                .form(formData)
                .header("Acs-Token", acsToken)
                .timeout(5000)
                .execute()) {
            log.info("Baidu image search request completed with status {}", response.getStatus());
            if (HttpStatus.HTTP_OK != response.getStatus()) {
                throw new BusinessException(ErrorCode.OPERATION_ERROR, "接口调用失败");
            }

            Map<String, Object> result = JSONUtil.toBean(response.body(), Map.class);
            if (result == null || !Integer.valueOf(0).equals(result.get("status"))) {
                throw new BusinessException(ErrorCode.OPERATION_ERROR, "接口调用失败");
            }
            Map<String, Object> data = (Map<String, Object>) result.get("data");
            String rawUrl = data == null ? null : (String) data.get("url");
            String searchResultUrl = rawUrl == null ? null : URLUtil.decode(rawUrl, StandardCharsets.UTF_8);
            if (searchResultUrl == null) {
                throw new BusinessException(ErrorCode.OPERATION_ERROR, "未返回有效结果");
            }
            return searchResultUrl;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("以图搜图调用失败", e);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "搜索失败");
        }
    }
}
