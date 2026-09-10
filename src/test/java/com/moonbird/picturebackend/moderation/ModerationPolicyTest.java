package com.moonbird.picturebackend.moderation;

import com.moonbird.picturebackend.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ModerationPolicyTest {
    private final ModerationPolicy policy = new ModerationPolicy();

    @Test void onlyPassContinuesEveryScene() {
        for (ModerationScene scene : ModerationScene.values())
            assertThat(policy.action(scene, ModerationDecision.PASS)).isEqualTo(ModerationPolicy.Action.CONTINUE);
    }
    @Test void reviewAndErrorQuarantineOnlyPrivateUploadAndControlledImport() {
        for (ModerationDecision decision : new ModerationDecision[]{ModerationDecision.REVIEW, ModerationDecision.ERROR}) {
            assertThat(policy.action(ModerationScene.GALLERY_UPLOAD, decision)).isEqualTo(ModerationPolicy.Action.QUARANTINE);
            assertThat(policy.action(ModerationScene.CONTROLLED_IMPORT, decision)).isEqualTo(ModerationPolicy.Action.QUARANTINE);
            assertThat(policy.action(ModerationScene.GENERATED_IMAGE, decision)).isEqualTo(ModerationPolicy.Action.REJECT);
            assertThat(policy.action(ModerationScene.PUBLICATION, decision)).isEqualTo(ModerationPolicy.Action.REJECT);
            assertThat(policy.action(ModerationScene.AI_PROMPT, decision)).isEqualTo(ModerationPolicy.Action.REJECT);
        }
    }
    @Test void blockAlwaysRejectsWithStableCode() {
        for (ModerationScene scene : ModerationScene.values())
            assertThat(policy.action(scene, ModerationDecision.BLOCK)).isEqualTo(ModerationPolicy.Action.REJECT);
        assertThat(policy.rejectionCode(ModerationDecision.BLOCK)).isEqualTo(ErrorCode.CONTENT_BLOCKED);
        assertThat(policy.rejectionCode(ModerationDecision.REVIEW)).isEqualTo(ErrorCode.CONTENT_REVIEW_REQUIRED);
        assertThat(policy.rejectionCode(ModerationDecision.ERROR)).isEqualTo(ErrorCode.SAFETY_SERVICE_UNAVAILABLE);
    }
}
