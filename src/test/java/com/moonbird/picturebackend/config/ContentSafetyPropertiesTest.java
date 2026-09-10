package com.moonbird.picturebackend.config;

import com.moonbird.picturebackend.moderation.ContentSafetyHealthIndicator;
import com.moonbird.picturebackend.moderation.ModerationProvider;
import com.moonbird.picturebackend.moderation.ModerationScene;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.actuate.health.Status;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ContentSafetyPropertiesTest {

    @Test
    void bindsEveryProductionSafetySetting() {
        var source = new MapConfigurationPropertySource(Map.ofEntries(
                Map.entry("content.safety.enabled", "true"),
                Map.entry("content.safety.policy-version", "policy-2026-09"),
                Map.entry("content.safety.timeout", "7s"),
                Map.entry("content.safety.pass-cache-ttl", "2m"),
                Map.entry("content.safety.max-text-chars", "4096"),
                Map.entry("content.safety.tencent.secret-id", "id-placeholder"),
                Map.entry("content.safety.tencent.secret-key", "key-placeholder"),
                Map.entry("content.safety.tencent.region", "ap-guangzhou"),
                Map.entry("content.safety.tencent.tms-biz-type-ai-input", "tms-ai"),
                Map.entry("content.safety.tencent.ims-biz-type-gallery-upload", "ims-upload"),
                Map.entry("content.safety.tencent.ims-biz-type-controlled-import", "ims-import"),
                Map.entry("content.safety.tencent.ims-biz-type-generated-image", "ims-generated"),
                Map.entry("content.safety.tencent.ims-biz-type-publication", "ims-publication")
        ));

        ContentSafetyProperties value = new Binder(source)
                .bind("content.safety", ContentSafetyProperties.class)
                .orElseThrow(() -> new AssertionError("content safety properties did not bind"));

        assertThat(value.isEnabled()).isTrue();
        assertThat(value.getPolicyVersion()).isEqualTo("policy-2026-09");
        assertThat(value.getTimeout()).isEqualTo(Duration.ofSeconds(7));
        assertThat(value.getPassCacheTtl()).isEqualTo(Duration.ofMinutes(2));
        assertThat(value.getMaxTextChars()).isEqualTo(4096);
        assertThat(value.getTencent().getSecretId()).isEqualTo("id-placeholder");
        assertThat(value.getTencent().getSecretKey()).isEqualTo("key-placeholder");
        assertThat(value.getTencent().getRegion()).isEqualTo("ap-guangzhou");
        assertThat(value.getTencent().getTmsBizTypeAiInput()).isEqualTo("tms-ai");
        assertThat(value.getTencent().getImsBizTypeGalleryUpload()).isEqualTo("ims-upload");
        assertThat(value.getTencent().getImsBizTypeControlledImport()).isEqualTo("ims-import");
        assertThat(value.getTencent().getImsBizTypeGeneratedImage()).isEqualTo("ims-generated");
        assertThat(value.getTencent().getImsBizTypePublication()).isEqualTo("ims-publication");
    }

    @Test
    void readinessIsOutOfServiceUnlessBothProvidersAreAvailable() {
        ContentSafetyProperties properties = new ContentSafetyProperties();
        properties.setEnabled(true);
        ModerationProvider text = mock(ModerationProvider.class);
        when(text.supports(ModerationScene.ContentKind.TEXT)).thenReturn(true);
        assertThat(new ContentSafetyHealthIndicator(properties, List.of(text)).health().getStatus())
                .isEqualTo(Status.OUT_OF_SERVICE);

        ModerationProvider image = mock(ModerationProvider.class);
        when(image.supports(ModerationScene.ContentKind.IMAGE)).thenReturn(true);
        assertThat(new ContentSafetyHealthIndicator(properties, List.of(text, image)).health().getStatus())
                .isEqualTo(Status.UP);
    }
}
