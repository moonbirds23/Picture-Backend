package com.moonbird.picturebackend.api.imageSerach.sub;

import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
public class GetImageFirstUrlApi {
    /**
     * 从GetImagePageUrl中获取到查询的相似图片的网址，通过Jsoup解析网页获取script中firstUrl后的地址信息
     */
    public static String getImageFirstUrl(String url) {

        try {
            // Jsoup 获取 HTML 文件
            Document document = Jsoup.connect(url)
                    .timeout(5000)
                    .get();

            // 获取所有的 <script> 标签
            Elements scriptElements = document.getElementsByTag("script");
            for (Element script : scriptElements) {
                String scriptContent = script.html();
                if (scriptContent.contains("\"firstUrl\"")) {
                    // 正则表达式提取 firstUrl
                    // group(0):"firstUrl":"https:\/\/graph.baidu.com\/ajax\/pcsimi?carousel=503"
                    // group(1)：https:\/\/graph.baidu.com\/ajax\/pcsimi?carousel=503 代表中间的(.*?)
                    Pattern pattern = Pattern.compile("\"firstUrl\"\\s*:\\s*\"(.*?)\"");
                    Matcher matcher = pattern.matcher(scriptContent);
                    if (matcher.find()) {
                        String firstUrl = matcher.group(1);
                        // 处理转义字符
                        firstUrl = firstUrl.replace("\\/", "/");
                        return firstUrl;
                    }
                }
            }
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "搜索失败");
        } catch (IOException e) {
            log.error("搜索失败", e);
            throw new RuntimeException(e);
        }
    }

    // 测试
    public static void main(String[] args) {
        String url = "https://graph.baidu.com/s?card_key=&entrance=GENERAL&extUiData[isLogoShow]=1&f=all&isLogoShow=1&session_id=18374021131174201702&sign=121483baad4631d9cf02901752051606&tpl_from=pc";
        String firstUrl = getImageFirstUrl(url);
        System.out.println(firstUrl);
    }
}
