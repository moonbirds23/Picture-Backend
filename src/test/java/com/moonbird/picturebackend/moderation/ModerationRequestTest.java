package com.moonbird.picturebackend.moderation;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModerationRequestTest {

    private static final String SHA256 = "a".repeat(64);

    @Test
    void payloadIsDefensivelyCopiedAndRedacted() {
        byte[] payload = {1, 2, 3};
        ModerationRequest request = new ModerationRequest(1, ModerationScene.GALLERY_UPLOAD,
                "upload-1", null, null, SHA256, "image/png", payload);
        payload[0] = 9;
        byte[] returned = request.payload();
        returned[1] = 9;
        assertThat(request.payload()).containsExactly(1, 2, 3);
        assertThat(request.toString()).contains("payload=<redacted>").doesNotContain("1, 2, 3");
    }

    @Test
    void pictureIdentityAndVersionMustTravelTogether() {
        assertThatThrownBy(() -> new ModerationRequest(1, ModerationScene.PUBLICATION,
                "picture-1", 1L, null, SHA256, "image/png", new byte[]{1}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ModerationRequest(1, ModerationScene.PUBLICATION,
                "picture-1", null, 1L, SHA256, "image/png", new byte[]{1}))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sceneContractDistinguishesTextAndAllImageLifecycles() {
        assertThat(ModerationScene.AI_PROMPT.contentKind()).isEqualTo(ModerationScene.ContentKind.TEXT);
        assertThat(ModerationScene.values()).filteredOn(
                scene -> scene.contentKind() == ModerationScene.ContentKind.IMAGE)
                .containsExactly(ModerationScene.GALLERY_UPLOAD, ModerationScene.CONTROLLED_IMPORT,
                        ModerationScene.GENERATED_IMAGE, ModerationScene.PUBLICATION);
    }
}
