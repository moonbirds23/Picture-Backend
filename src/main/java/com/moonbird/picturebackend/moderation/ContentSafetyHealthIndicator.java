package com.moonbird.picturebackend.moderation;

import com.moonbird.picturebackend.config.ContentSafetyProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

import java.util.List;

@Component("contentSafety")
@RequiredArgsConstructor
public class ContentSafetyHealthIndicator implements HealthIndicator {
    private final ContentSafetyProperties properties;
    private final List<ModerationProvider> providers;

    @Override
    public Health health() {
        boolean text = providers.stream().anyMatch(p -> p.supports(ModerationScene.ContentKind.TEXT));
        boolean image = providers.stream().anyMatch(p -> p.supports(ModerationScene.ContentKind.IMAGE));
        if (!properties.isEnabled() || !text || !image) {
            return Health.outOfService().withDetail("enabled", properties.isEnabled())
                    .withDetail("textProvider", text).withDetail("imageProvider", image)
                    .withDetail("policyVersion", properties.getPolicyVersion()).build();
        }
        return Health.up().withDetail("policyVersion", properties.getPolicyVersion())
                .withDetail("textProvider", true).withDetail("imageProvider", true).build();
    }
}
