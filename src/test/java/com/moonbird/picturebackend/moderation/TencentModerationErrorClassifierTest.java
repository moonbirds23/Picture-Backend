package com.moonbird.picturebackend.moderation;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TencentModerationErrorClassifierTest {

    @Test
    void classifiesFrozenFailureCategories() {
        assertThat(classify("AuthFailure.SignatureFailure", null, false))
                .isEqualTo(ModerationErrorCategory.AUTHENTICATION);
        assertThat(classify("ResourceUnavailable.InArrears", null, false))
                .isEqualTo(ModerationErrorCategory.BILLING);
        assertThat(classify("RequestLimitExceeded", null, false))
                .isEqualTo(ModerationErrorCategory.RATE_LIMIT);
        assertThat(classify("InternalError", null, false))
                .isEqualTo(ModerationErrorCategory.UPSTREAM_SERVER);
        assertThat(classify("InvalidParameter.ErrBizType", null, false))
                .isEqualTo(ModerationErrorCategory.CONFIGURATION);
    }

    @Test
    void transportFactsTakePrecedenceAndUnknownNeverLooksSuccessful() {
        assertThat(classify(null, 429, false)).isEqualTo(ModerationErrorCategory.RATE_LIMIT);
        assertThat(classify(null, 503, false)).isEqualTo(ModerationErrorCategory.UPSTREAM_SERVER);
        assertThat(classify("AuthFailure.SignatureFailure", 401, true))
                .isEqualTo(ModerationErrorCategory.TIMEOUT);
        assertThat(classify("SomethingNew", null, false)).isEqualTo(ModerationErrorCategory.UNKNOWN);
    }

    private static ModerationErrorCategory classify(String code, Integer status, boolean timedOut) {
        return TencentModerationErrorClassifier.classify(code, status, timedOut);
    }
}
