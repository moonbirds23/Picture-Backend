package com.moonbird.picturebackend.moderation;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.core.read.ListAppender;
import com.moonbird.picturebackend.config.ContentSafetyProperties;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;
import com.tencentcloudapi.ims.v20201229.ImsClient;
import com.tencentcloudapi.ims.v20201229.models.ImageModerationResponse;
import com.tencentcloudapi.tms.v20201229.TmsClient;
import com.tencentcloudapi.tms.v20201229.models.TextModerationResponse;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TencentModerationProviderTest {

    @Test
    void rateLimitRetriesOnceThenReturnsStableError() throws Exception {
        TmsClient client = mock(TmsClient.class);
        TencentCloudSDKException failure = mock(TencentCloudSDKException.class);
        when(failure.getErrorCode()).thenReturn("RequestLimitExceeded");
        when(failure.getMessage()).thenReturn("rate limited");
        when(client.TextModeration(any())).thenThrow(failure);

        ModerationResult result = new TencentTextModerationProvider(client, properties())
                .moderate(textRequest("retry-marker"));

        assertThat(result.decision()).isEqualTo(ModerationDecision.ERROR);
        assertThat(result.errorCategory()).isEqualTo(ModerationErrorCategory.RATE_LIMIT);
        verify(client, times(2)).TextModeration(any());
    }

    @Test
    void serverFailureRetriesButMalformedResponseFailsClosedWithoutRetry() throws Exception {
        ImsClient serverClient = mock(ImsClient.class);
        TencentCloudSDKException serverFailure = mock(TencentCloudSDKException.class);
        when(serverFailure.getErrorCode()).thenReturn("InternalError");
        when(serverFailure.getMessage()).thenReturn("upstream failed");
        when(serverClient.ImageModeration(any())).thenThrow(serverFailure);
        ModerationResult failed = new TencentImageModerationProvider(serverClient, properties())
                .moderate(imageRequest("server-marker"));
        assertThat(failed.decision()).isEqualTo(ModerationDecision.ERROR);
        assertThat(failed.errorCategory()).isEqualTo(ModerationErrorCategory.UPSTREAM_SERVER);
        verify(serverClient, times(2)).ImageModeration(any());

        ImsClient malformedClient = mock(ImsClient.class);
        ImageModerationResponse malformed = new ImageModerationResponse();
        malformed.setRequestId("controlled-request-id");
        when(malformedClient.ImageModeration(any())).thenReturn(malformed);
        ModerationResult malformedResult = new TencentImageModerationProvider(malformedClient, properties())
                .moderate(imageRequest("malformed-marker"));
        assertThat(malformedResult.decision()).isEqualTo(ModerationDecision.ERROR);
        assertThat(malformedResult.errorCategory()).isEqualTo(ModerationErrorCategory.MALFORMED_RESPONSE);
        verify(malformedClient).ImageModeration(any());
    }

    @Test
    void auditLogContainsOnlyControlledMetadata() throws Exception {
        String prompt = "prompt-private-marker";
        String bearer = "Bearer-private-marker";
        String secret = "secret-private-marker";
        String encoded = java.util.Base64.getEncoder().encodeToString(prompt.getBytes(StandardCharsets.UTF_8));
        TmsClient client = mock(TmsClient.class);
        TextModerationResponse response = new TextModerationResponse();
        response.setSuggestion("Pass");
        response.setLabel("Normal");
        response.setScore(0L);
        response.setRequestId("controlled-request-id");
        when(client.TextModeration(any())).thenReturn(response);

        Logger logger = (Logger) LoggerFactory.getLogger(TencentTextModerationProvider.class);
        ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        Level previous = logger.getLevel();
        logger.setLevel(Level.INFO);
        try {
            ModerationResult result = new TencentTextModerationProvider(client, properties())
                    .moderate(textRequest(prompt + bearer + secret));
            assertThat(result.decision()).isEqualTo(ModerationDecision.PASS);
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previous);
        }
        String logs = appender.list.stream().map(event -> event.getFormattedMessage())
                .reduce("", (left, right) -> left + "\n" + right);
        assertThat(logs).contains("scene=AI_PROMPT", "decision=PASS", "requestId=controlled-request-id")
                .doesNotContain(prompt, bearer, secret, encoded);
    }

    private static ContentSafetyProperties properties() {
        ContentSafetyProperties properties = new ContentSafetyProperties();
        properties.setEnabled(true);
        properties.setPolicyVersion("g1-test");
        properties.getTencent().setTmsBizTypeAiInput("tms-test");
        properties.getTencent().setImsBizTypeGalleryUpload("ims-upload");
        properties.getTencent().setImsBizTypeControlledImport("ims-import");
        properties.getTencent().setImsBizTypeGeneratedImage("ims-generated");
        properties.getTencent().setImsBizTypePublication("ims-publication");
        return properties;
    }

    private static ModerationRequest textRequest(String content) throws Exception {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        return new ModerationRequest(7, ModerationScene.AI_PROMPT, "turn-1", null, null,
                sha256(bytes), "text/plain", bytes);
    }

    private static ModerationRequest imageRequest(String content) throws Exception {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        return new ModerationRequest(7, ModerationScene.GALLERY_UPLOAD, "image-1", null, null,
                sha256(bytes), "image/png", bytes);
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
