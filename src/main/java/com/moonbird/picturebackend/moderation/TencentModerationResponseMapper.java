package com.moonbird.picturebackend.moderation;

import java.time.Instant;
import java.util.Locale;

/** Pure mapping only; this class has no Tencent SDK dependency and performs no business admission. */
public final class TencentModerationResponseMapper {

    private TencentModerationResponseMapper() {
    }

    public static ModerationResult map(String provider, String bizType, String suggestion,
                                       String label, String subLabel, Long score,
                                       String requestId, long latencyMs, Instant checkedAt) {
        if (isBlank(suggestion) || isBlank(label) || isBlank(requestId) || score == null
                || score < 0 || score > 100) {
            return malformed(provider, bizType, latencyMs, checkedAt);
        }
        ModerationDecision decision = switch (suggestion.trim().toUpperCase(Locale.ROOT)) {
            case "PASS" -> ModerationDecision.PASS;
            case "REVIEW" -> ModerationDecision.REVIEW;
            case "BLOCK" -> ModerationDecision.BLOCK;
            default -> ModerationDecision.ERROR;
        };
        if (decision == ModerationDecision.ERROR) {
            return malformed(provider, bizType, latencyMs, checkedAt);
        }
        return new ModerationResult(decision, label, blankToNull(subLabel), score.intValue(),
                provider, requestId, bizType, latencyMs, null, checkedAt);
    }

    public static ModerationResult failure(String provider, String bizType,
                                           ModerationErrorCategory category,
                                           long latencyMs, Instant checkedAt) {
        return new ModerationResult(ModerationDecision.ERROR, null, null, null, provider,
                null, bizType, latencyMs, category == null ? ModerationErrorCategory.UNKNOWN : category,
                checkedAt);
    }

    private static ModerationResult malformed(String provider, String bizType,
                                               long latencyMs, Instant checkedAt) {
        return failure(provider, bizType, ModerationErrorCategory.MALFORMED_RESPONSE,
                latencyMs, checkedAt);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String blankToNull(String value) {
        return isBlank(value) ? null : value;
    }
}
