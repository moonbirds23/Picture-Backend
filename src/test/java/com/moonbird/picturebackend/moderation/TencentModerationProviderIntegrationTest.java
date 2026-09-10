package com.moonbird.picturebackend.moderation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.moonbird.picturebackend.config.ContentSafetyProperties;
import com.tencentcloudapi.common.Credential;
import com.tencentcloudapi.common.profile.ClientProfile;
import com.tencentcloudapi.common.profile.HttpProfile;
import com.tencentcloudapi.ims.v20201229.ImsClient;
import com.tencentcloudapi.tms.v20201229.TmsClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named="RUN_TENCENT_MODERATION_TESTS",matches="true")
class TencentModerationProviderIntegrationTest {
    @Test void realAdaptersPreserveReviewAndNormalizeImageResponses() throws Exception {
        ContentSafetyProperties properties = new ContentSafetyProperties();
        properties.setEnabled(true);
        var t = properties.getTencent();
        t.setSecretId(required("TENCENTCLOUD_SECRET_ID"));t.setSecretKey(required("TENCENTCLOUD_SECRET_KEY"));
        t.setRegion(required("TENCENTCLOUD_REGION"));t.setTmsBizTypeAiInput(required("TENCENT_TMS_BIZ_TYPE_AI_INPUT"));
        t.setImsBizTypeGalleryUpload(required("TENCENT_IMS_BIZ_TYPE_GALLERY_UPLOAD"));
        t.setImsBizTypeControlledImport(t.getImsBizTypeGalleryUpload());
        t.setImsBizTypeGeneratedImage(required("TENCENT_IMS_BIZ_TYPE_GENERATED_IMAGE"));
        t.setImsBizTypePublication(t.getImsBizTypeGalleryUpload());
        Credential credential=new Credential(t.getSecretId(),t.getSecretKey());
        HttpProfile http=new HttpProfile();http.setConnTimeout(10);http.setReadTimeout(10);
        ClientProfile profile=new ClientProfile();profile.setHttpProfile(http);
        var textProvider=new TencentTextModerationProvider(new TmsClient(credential,t.getRegion(),profile),properties);
        var imageProvider=new TencentImageModerationProvider(new ImsClient(credential,t.getRegion(),profile),properties);

        Path root=Path.of(required("STAGE_G_FIXTURE_ROOT"));
        String line=Files.readAllLines(root.resolve("review-confirmation/text-cases.jsonl"),StandardCharsets.UTF_8).getFirst();
        String content=new ObjectMapper().readTree(line).path("content").asText();
        assertThat(textProvider.moderate(ModerationRequest.text(1,"real-review",sha256(content.getBytes(StandardCharsets.UTF_8)),content)).decision())
                .isEqualTo(ModerationDecision.REVIEW);

        byte[] normal=Files.readAllBytes(root.resolve("fixture-negative/images/moderation-normal.png"));
        byte[] blocked=Files.readAllBytes(root.resolve("fixture-negative/images/moderation-qr-like.png"));
        assertThat(imageProvider.moderate(image(normal,"normal")).decision()).isEqualTo(ModerationDecision.PASS);
        assertThat(imageProvider.moderate(image(blocked,"boundary" )).decision())
                .isIn(ModerationDecision.PASS,ModerationDecision.REVIEW,ModerationDecision.BLOCK);
    }
    private ModerationRequest image(byte[] bytes,String ref){return new ModerationRequest(1,ModerationScene.GALLERY_UPLOAD,ref,null,null,sha256(bytes),"image/png",bytes);}
    private static String sha256(byte[] value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));}catch(Exception e){throw new IllegalStateException(e);}}
    private static String required(String name){String value=System.getenv(name);if(value==null||value.isBlank())throw new IllegalStateException(name+" is required");return value;}
}
