package com.moonbird.picturebackend.health;

import java.time.Instant;

/** Deliberately contains no endpoint, credential, request, image, or provider payload. */
public record ComponentHealth(
        String component,
        ComponentStatus status,
        Instant checkedAt,
        Instant lastSuccessAt,
        HealthErrorCategory errorCategory,
        long cacheAge) {
}
