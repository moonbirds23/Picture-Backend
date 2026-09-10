package com.moonbird.picturebackend.moderation;

import com.moonbird.picturebackend.config.ContentSafetyProperties;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;
import com.tencentcloudapi.tms.v20201229.TmsClient;
import com.tencentcloudapi.tms.v20201229.models.TextModerationRequest;
import com.tencentcloudapi.tms.v20201229.models.TextModerationResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Base64;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "content.safety", name = "enabled", havingValue = "true")
public class TencentTextModerationProvider implements ModerationProvider {
    private final TmsClient client;
    private final ContentSafetyProperties properties;

    @Override
    public boolean supports(ModerationScene.ContentKind contentKind) {
        return contentKind == ModerationScene.ContentKind.TEXT;
    }

    @Override
    public ModerationResult moderate(ModerationRequest input) {
        String bizType = properties.getTencent().getTmsBizTypeAiInput();
        long started = System.nanoTime();
        for (int attempt = 1; attempt <= 2; attempt++) try {
            TextModerationRequest request = new TextModerationRequest();
            request.setBizType(bizType);
            request.setType("TEXT");
            request.setDataId(dataId(input));
            request.setContent(Base64.getEncoder().encodeToString(input.payload()));
            TextModerationResponse response = client.TextModeration(request);
            ModerationResult result = TencentModerationResponseMapper.map(providerName(), bizType,
                    response.getSuggestion(), response.getLabel(), response.getSubLabel(), response.getScore(),
                    response.getRequestId(), elapsed(started), Instant.now());
            audit(input, result);
            return result;
        } catch (TencentCloudSDKException exception) {
            ModerationErrorCategory category = TencentModerationErrorClassifier.classify(exception.getErrorCode(), null,
                    exception.getMessage() != null && exception.getMessage().toLowerCase().contains("timeout"));
            if (attempt == 1 && retryable(category)) continue;
            ModerationResult result = TencentModerationResponseMapper.failure(providerName(), bizType, category,
                    elapsed(started), Instant.now());
            audit(input, result);
            return result;
        } catch (RuntimeException exception) {
            ModerationResult result = TencentModerationResponseMapper.failure(providerName(), bizType,
                    ModerationErrorCategory.UNKNOWN, elapsed(started), Instant.now());
            audit(input, result);
            return result;
        }
        return TencentModerationResponseMapper.failure(providerName(), bizType,
                ModerationErrorCategory.UNKNOWN, elapsed(started), Instant.now());
    }

    @Override public String providerName() { return "TENCENT_TMS"; }
    private static String dataId(ModerationRequest request) { return request.contentSha256().substring(0, 32); }
    private static long elapsed(long started) { return Math.max(0, (System.nanoTime() - started) / 1_000_000); }
    private static boolean retryable(ModerationErrorCategory category) {
        return category == ModerationErrorCategory.RATE_LIMIT || category == ModerationErrorCategory.UPSTREAM_SERVER;
    }
    private void audit(ModerationRequest input, ModerationResult result) {
        log.info("content_moderation provider={} scene={} decision={} errorCategory={} latencyMs={} requestId={}",
                providerName(), input.scene(), result.decision(), result.errorCategory(), result.latencyMs(),
                result.providerRequestId());
    }
}
