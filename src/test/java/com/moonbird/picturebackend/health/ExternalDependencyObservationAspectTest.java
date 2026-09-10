package com.moonbird.picturebackend.health;

import com.moonbird.picturebackend.moderation.ModerationDecision;
import com.moonbird.picturebackend.moderation.ModerationErrorCategory;
import com.moonbird.picturebackend.moderation.ModerationResult;
import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExternalDependencyObservationAspectTest {
    @Test
    void moderationErrorBecomesSanitizedDegradedState() throws Throwable {
        var registry = new PassiveDependencyHealthRegistry(List.of("TMS", "IMS"),
                Duration.ofMinutes(1), Clock.systemUTC());
        var aspect = new ExternalDependencyObservationAspect(registry);
        ProceedingJoinPoint invocation = mock(ProceedingJoinPoint.class);
        when(invocation.proceed()).thenReturn(new ModerationResult(ModerationDecision.ERROR,
                null, null, null, "TENCENT_TMS", null, null, 20,
                ModerationErrorCategory.TIMEOUT, Instant.now()));

        aspect.tms(invocation);

        assertThat(registry.snapshot("TMS")).satisfies(value -> {
            assertThat(value.status()).isEqualTo(ComponentStatus.DEGRADED);
            assertThat(value.errorCategory()).isEqualTo(HealthErrorCategory.TIMEOUT);
        });
    }
}
