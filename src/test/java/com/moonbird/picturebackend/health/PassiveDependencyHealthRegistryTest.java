package com.moonbird.picturebackend.health;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PassiveDependencyHealthRegistryTest {
    @Test
    void passivelyCachesAndExpiresExternalStatus() {
        MutableClock clock = new MutableClock(Instant.parse("2026-09-10T00:00:00Z"));
        var registry = new PassiveDependencyHealthRegistry(List.of("COS", "TMS", "IMS"),
                Duration.ofSeconds(30), clock);

        registry.success("COS");
        clock.advance(Duration.ofSeconds(4));
        registry.failure("TMS", HealthErrorCategory.RATE_LIMIT);
        assertThat(registry.snapshot("COS").status()).isEqualTo(ComponentStatus.UP);
        assertThat(registry.snapshot("TMS").status()).isEqualTo(ComponentStatus.DEGRADED);
        assertThat(registry.snapshot("IMS").status()).isEqualTo(ComponentStatus.UNKNOWN);

        clock.advance(Duration.ofSeconds(31));
        assertThat(registry.snapshot("TMS")).satisfies(value -> {
            assertThat(value.status()).isEqualTo(ComponentStatus.UNKNOWN);
            assertThat(value.errorCategory()).isEqualTo(HealthErrorCategory.STALE);
            assertThat(value.cacheAge()).isEqualTo(31_000);
        });
    }

    @Test
    void actuatorDetailsContainOnlyFrozenSanitizedFields() {
        var registry = new PassiveDependencyHealthRegistry(List.of("COS"),
                Duration.ofMinutes(1), Clock.systemUTC());
        registry.failure("COS", HealthErrorCategory.CONNECTION);

        var health = new PassiveDependencyHealthIndicator("COS", registry).health();
        assertThat(health.getStatus().getCode()).isEqualTo("DEGRADED");
        assertThat(health.getDetails()).containsOnlyKeys("component", "status", "checkedAt",
                "lastSuccessAt", "errorCategory", "cacheAge");
    }

    private static final class MutableClock extends Clock {
        private Instant instant;
        private MutableClock(Instant instant) { this.instant = instant; }
        void advance(Duration duration) { instant = instant.plus(duration); }
        @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return instant; }
    }
}
