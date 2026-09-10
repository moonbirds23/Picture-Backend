package com.moonbird.picturebackend.moderation;

import java.time.Instant;
import java.util.Objects;

public record ModerationResult(
        ModerationDecision decision,
        String label,
        String subLabel,
        Integer score,
        String provider,
        String providerRequestId,
        String bizType,
        long latencyMs,
        ModerationErrorCategory errorCategory,
        Instant checkedAt) {

    public ModerationResult {
        Objects.requireNonNull(decision, "decision");
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(checkedAt, "checkedAt");
        if (score != null && (score < 0 || score > 100)) {
            throw new IllegalArgumentException("score must be between 0 and 100");
        }
        if (latencyMs < 0) {
            throw new IllegalArgumentException("latencyMs must not be negative");
        }
        if ((decision == ModerationDecision.ERROR) != (errorCategory != null)) {
            throw new IllegalArgumentException("errorCategory must be present only for ERROR decisions");
        }
    }

    public boolean allowsProceeding() {
        return decision.allowsProceeding();
    }
}
