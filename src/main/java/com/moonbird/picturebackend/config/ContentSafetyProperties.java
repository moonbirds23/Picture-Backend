package com.moonbird.picturebackend.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Data
@Component
@ConfigurationProperties(prefix = "content.safety")
public class ContentSafetyProperties {
    private boolean enabled;
    private String policyVersion = "g1-v1";
    private Duration timeout = Duration.ofSeconds(10);
    private Duration passCacheTtl = Duration.ofMinutes(5);
    private int maxTextChars = 10_000;
    private Tencent tencent = new Tencent();

    @Data
    public static class Tencent {
        private String secretId;
        private String secretKey;
        private String region;
        private String tmsBizTypeAiInput;
        private String imsBizTypeGalleryUpload;
        private String imsBizTypeControlledImport;
        private String imsBizTypeGeneratedImage;
        private String imsBizTypePublication;
    }
}
