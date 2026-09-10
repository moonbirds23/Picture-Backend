package com.moonbird.picturebackend.config;

import com.tencentcloudapi.common.Credential;
import com.tencentcloudapi.common.profile.ClientProfile;
import com.tencentcloudapi.common.profile.HttpProfile;
import com.tencentcloudapi.ims.v20201229.ImsClient;
import com.tencentcloudapi.tms.v20201229.TmsClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

@Configuration
@ConditionalOnProperty(prefix = "content.safety", name = "enabled", havingValue = "true")
public class TencentModerationConfig {

    @Bean
    Credential moderationCredential(ContentSafetyProperties properties) {
        var tencent = properties.getTencent();
        require(tencent.getSecretId(), "content.safety.tencent.secret-id");
        require(tencent.getSecretKey(), "content.safety.tencent.secret-key");
        require(tencent.getRegion(), "content.safety.tencent.region");
        require(properties.getPolicyVersion(), "content.safety.policy-version");
        require(tencent.getTmsBizTypeAiInput(), "content.safety.tencent.tms-biz-type-ai-input");
        require(tencent.getImsBizTypeGalleryUpload(), "content.safety.tencent.ims-biz-type-gallery-upload");
        require(tencent.getImsBizTypeGeneratedImage(), "content.safety.tencent.ims-biz-type-generated-image");
        return new Credential(tencent.getSecretId(), tencent.getSecretKey());
    }

    @Bean
    TmsClient tmsClient(Credential credential, ContentSafetyProperties properties) {
        return new TmsClient(credential, properties.getTencent().getRegion(), profile(properties));
    }

    @Bean
    ImsClient imsClient(Credential credential, ContentSafetyProperties properties) {
        return new ImsClient(credential, properties.getTencent().getRegion(), profile(properties));
    }

    private static ClientProfile profile(ContentSafetyProperties properties) {
        long seconds = Math.max(1, properties.getTimeout().toSeconds());
        HttpProfile http = new HttpProfile();
        http.setConnTimeout((int) Math.min(seconds, 10));
        http.setReadTimeout((int) seconds);
        ClientProfile profile = new ClientProfile();
        profile.setHttpProfile(http);
        return profile;
    }

    private static void require(String value, String property) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalStateException(property + " must be configured when content safety is enabled");
        }
    }
}
