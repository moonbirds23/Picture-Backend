package com.moonbird.picturebackend.cache;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.cache")
public class CacheProperties {

    /**
     * Cache mode for public gallery queries:
     * <ul>
     *   <li>{@code multi-level} (default): L1 Caffeine + L2 Redis DB 0</li>
     *   <li>{@code redis-only}: L2 Redis DB 0 only (for benchmark comparison)</li>
     *   <li>{@code none}: direct PostgreSQL bypass (for benchmark comparison)</li>
     * </ul>
     */
    private String mode = "multi-level";

    private long l1MaxSize = 2000L;
    private long l1TtlSeconds = 45L;

    private long l2TtlSeconds = 300L;
    private long l2JitterSeconds = 60L;

    private long emptyTtlSeconds = 30L;
    private long singleflightLockTtlMs = 3000L;

    private long identityL1MaxSize = 5000L;
    private long identityL1TtlSeconds = 15L;

    private boolean pubsubEnabled = true;
}
