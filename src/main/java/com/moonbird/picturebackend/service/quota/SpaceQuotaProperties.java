package com.moonbird.picturebackend.service.quota;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.quota")
public class SpaceQuotaProperties {

    /**
     * Quota enforcement strategy: {@code db-cas} (default) or {@code redis-lua}.
     */
    private String strategy = "db-cas";

    /**
     * TTL for cached/reserved space quota counters in Redis DB 0 when using {@code redis-lua}.
     */
    private long redisTtlSeconds = 120L;
}
