package com.moonbird.picturebackend.moderation;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class TencentModerationResponseMapperTest {

    private static final Instant CHECKED_AT = Instant.parse("2026-09-09T00:00:00Z");

    @Test
    void mapsAllDocumentedSuggestions() {
        assertThat(map("Pass").decision()).isEqualTo(ModerationDecision.PASS);
        assertThat(map("Review").decision()).isEqualTo(ModerationDecision.REVIEW);
        assertThat(map("Block").decision()).isEqualTo(ModerationDecision.BLOCK);
    }

    @Test
    void unknownOrMissingSuggestionFailsClosed() {
        assertMalformed(map("Allow"));
        assertMalformed(map(null));
        assertMalformed(map(" "));
    }

    @Test
    void missingRequiredFieldsAndInvalidScoreFailClosed() {
        assertMalformed(TencentModerationResponseMapper.map(
                "TENCENT_TMS", "biz", "Pass", null, null, 10L, "request", 2, CHECKED_AT));
        assertMalformed(TencentModerationResponseMapper.map(
                "TENCENT_TMS", "biz", "Pass", "Normal", null, null, "request", 2, CHECKED_AT));
        assertMalformed(TencentModerationResponseMapper.map(
                "TENCENT_TMS", "biz", "Pass", "Normal", null, 101L, "request", 2, CHECKED_AT));
        assertMalformed(TencentModerationResponseMapper.map(
                "TENCENT_TMS", "biz", "Pass", "Normal", null, 10L, null, 2, CHECKED_AT));
    }

    @Test
    void providerFailuresNeverBecomePass() {
        for (ModerationErrorCategory category : ModerationErrorCategory.values()) {
            ModerationResult result = TencentModerationResponseMapper.failure(
                    "TENCENT_IMS", "biz", category, 8, CHECKED_AT);
            assertThat(result.decision()).isEqualTo(ModerationDecision.ERROR);
            assertThat(result.errorCategory()).isEqualTo(category);
            assertThat(result.allowsProceeding()).isFalse();
        }
    }

    @Test
    void onlyPassAllowsProceeding() {
        assertThat(map("Pass").allowsProceeding()).isTrue();
        assertThat(map("Review").allowsProceeding()).isFalse();
        assertThat(map("Block").allowsProceeding()).isFalse();
        assertThat(map("Unexpected").allowsProceeding()).isFalse();
    }

    private static ModerationResult map(String suggestion) {
        return TencentModerationResponseMapper.map(
                "TENCENT_TMS", "biz", suggestion, "Normal", "", 10L,
                "request-id", 2, CHECKED_AT);
    }

    private static void assertMalformed(ModerationResult result) {
        assertThat(result.decision()).isEqualTo(ModerationDecision.ERROR);
        assertThat(result.errorCategory()).isEqualTo(ModerationErrorCategory.MALFORMED_RESPONSE);
        assertThat(result.allowsProceeding()).isFalse();
    }
}
