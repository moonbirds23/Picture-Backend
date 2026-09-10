package com.moonbird.picturebackend.moderation;

import com.moonbird.picturebackend.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ModerationErrorContractTest {

    @Test
    void exposesFrozenModerationCodes() {
        assertThat(ErrorCode.CONTENT_BLOCKED.getCode()).isEqualTo(40200);
        assertThat(ErrorCode.CONTENT_REVIEW_REQUIRED.getCode()).isEqualTo(40201);
        assertThat(ErrorCode.SAFETY_SERVICE_UNAVAILABLE.getCode()).isEqualTo(50210);
    }
}
