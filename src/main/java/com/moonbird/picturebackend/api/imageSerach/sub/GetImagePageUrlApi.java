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

    /**
     * 获取图片页面地址
     *
     * @param imageUrl
     * @return
     */
    public static String getImagePageUrl(String imageUrl) {
        // 1. 准备请求参数
        Map<String, Object> formData = new HashMap<>();
        String acsToken = "H5DUEv/IWekdCSFGEzUoDqgKU/gn5nv6Q3f4Mxg0woQsfs4T3f7ifcAaFWo5CKss7GOQ7XRQ4rqgZvjDL07WESXWilcFGsdUa+aMYeOAzzLHLOzIbAUAHspSBI54RDAO21cogtWRgLfXKKW5YUoWyoA28N9k/y3PYo79asJ2n0Y8Syd0RwneNz0xJGOxAFhdB3jMplV0ahqvxc+pSBXsiS8TB9TVu21Z5Z77czYzc4BI4bh5+HzUKwuAM3ZLAhDRADkCIsd7L4PNPe9nwMDMazxBs+UbFMLzoa6IbYcb3biHWSMSVhyJFjaiLUc3JGgMylLejhFd1t1k0wZTudTZHlrxk3ZGaRrZ+fhd4dMv0k0zCCc0omsp3VnrwcMVcCuNLrg5rN8EOk4hTS182P3ArcbUWXtZeLPJlYxIiMO1lAV9fyxJ406/wOeAG+vbh0LX3O8PDgHqxyyLI9SxOC4icHZb0hLK4zuuuT6eX/JJUlaVXNmvXHoZh/CYrPJqWxzP";
        formData.put("image", imageUrl);
        formData.put("tn", "pc");
        formData.put("from", "pc");
        formData.put("image_source", "PC_UPLOAD_URL");
        // 获取当前时间戳
        long uptime = System.currentTimeMillis();
        // 请求地址
        String url = "https://graph.baidu.com/upload?uptime=" + uptime;

        try {
            // 2. 发送 POST 请求到百度接口
            HttpResponse response = HttpRequest.post(url)
                    .form(formData)
                    .header("Acs-Token", acsToken)
                    .timeout(5000)
                    .execute();

            // 3. 处理响应结果
            log.info("Request URL: {}", url);
            log.info("Request Form Data: {}", formData);
            log.info("Response Status: {}", response.getStatus());
            log.info("Response Body: {}", response.body());

            // 判断响应状态
            if (HttpStatus.HTTP_OK != response.getStatus()) {
                throw new BusinessException(ErrorCode.OPERATION_ERROR, "接口调用失败");
            }
            // 解析响应
            String responseBody = response.body();
            Map<String, Object> result = JSONUtil.toBean(responseBody, Map.class);

            // 3. 处理响应结果
            if (result == null || !Integer.valueOf(0).equals(result.get("status"))) {
                throw new BusinessException(ErrorCode.OPERATION_ERROR, "接口调用失败");
            }
            Map<String, Object> data = (Map<String, Object>) result.get("data");
            String rawUrl = (String) data.get("url");
            // 对 URL 进行解码
            String searchResultUrl = URLUtil.decode(rawUrl, StandardCharsets.UTF_8);
            // 如果 URL 为空
            if (searchResultUrl == null) {
                throw new BusinessException(ErrorCode.OPERATION_ERROR, "未返回有效结果");
            }
            return searchResultUrl;
        } catch (Exception e) {
            log.error("搜索失败", e);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "搜索失败");
        }
    }

    public static void main(String[] args) {
        // 测试以图搜图功能
        String imageUrl = "https://www.baidu.com/img/flexible/logo/pc/result.png";
        String result = getImagePageUrl(imageUrl);
        System.out.println("搜索成功，结果 URL：" + result);
    }
}
