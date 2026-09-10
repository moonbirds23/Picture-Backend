package com.moonbird.picturebackend.exception;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    @Test
    void multipartLimitUses413WithStableBusinessEnvelope() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        var properties = new com.moonbird.picturebackend.config.PictureUploadProperties();
        var body = new GlobalExceptionHandler(properties).maxUploadSizeExceededException(
                new MaxUploadSizeExceededException(10 * 1024 * 1024L), response);

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(body.getCode()).isEqualTo(ErrorCode.PARAMS_ERROR.getCode());
        assertThat(body.getMessage()).isEqualTo("图片大小不能超过 10MB");
    }
}
