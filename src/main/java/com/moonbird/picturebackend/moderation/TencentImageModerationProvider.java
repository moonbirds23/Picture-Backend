package com.moonbird.picturebackend.moderation;

import com.moonbird.picturebackend.config.ContentSafetyProperties;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;
import com.tencentcloudapi.ims.v20201229.ImsClient;
import com.tencentcloudapi.ims.v20201229.models.ImageModerationRequest;
import com.tencentcloudapi.ims.v20201229.models.ImageModerationResponse;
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
public class TencentImageModerationProvider implements ModerationProvider {
    private final ImsClient client;
    private final ContentSafetyProperties properties;

    @Override
    public boolean supports(ModerationScene.ContentKind contentKind) {
        return contentKind == ModerationScene.ContentKind.IMAGE;
    }

    @Override
    public ModerationResult moderate(ModerationRequest input) {
        String bizType = bizType(input.scene());
        long started = System.nanoTime();
        for (int attempt = 1; attempt <= 2; attempt++) try {
            ImageModerationRequest request = new ImageModerationRequest();
            request.setBizType(bizType);
            request.setType("IMAGE");
            request.setDataId(input.contentSha256().substring(0, 32));
            request.setFileContent(Base64.getEncoder().encodeToString(input.payload()));
            ImageModerationResponse response = client.ImageModeration(request);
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

    private String bizType(ModerationScene scene) {
        var value = properties.getTencent();
        return switch (scene) {
            case GALLERY_UPLOAD -> value.getImsBizTypeGalleryUpload();
            case CONTROLLED_IMPORT -> fallbackToUpload(value.getImsBizTypeControlledImport());
            case GENERATED_IMAGE -> value.getImsBizTypeGeneratedImage();
            case PUBLICATION -> fallbackToUpload(value.getImsBizTypePublication());
            default -> throw new IllegalArgumentException("Unsupported image moderation scene: " + scene);
        };
    }

    /** URL 导入与发布未建独立 BizType 时，回退到图库上传策略（用户确认的收敛口径）。 */
    private String fallbackToUpload(String bizType) {
        return org.springframework.util.StringUtils.hasText(bizType)
                ? bizType : properties.getTencent().getImsBizTypeGalleryUpload();
    }

    @Override public String providerName() { return "TENCENT_IMS"; }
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
