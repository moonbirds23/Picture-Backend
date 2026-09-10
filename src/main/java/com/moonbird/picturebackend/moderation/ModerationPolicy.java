package com.moonbird.picturebackend.moderation;

import com.moonbird.picturebackend.exception.ErrorCode;
import org.springframework.stereotype.Component;

@Component
public class ModerationPolicy {
    public enum Action { CONTINUE, QUARANTINE, REJECT }

    public Action action(ModerationScene scene, ModerationDecision decision) {
        if (decision == ModerationDecision.PASS) return Action.CONTINUE;
        if ((scene == ModerationScene.GALLERY_UPLOAD || scene == ModerationScene.CONTROLLED_IMPORT)
                && (decision == ModerationDecision.REVIEW || decision == ModerationDecision.ERROR)) {
            return Action.QUARANTINE;
        }
        return Action.REJECT;
    }

    public ErrorCode rejectionCode(ModerationDecision decision) {
        return switch (decision) {
            case BLOCK -> ErrorCode.CONTENT_BLOCKED;
            case REVIEW -> ErrorCode.CONTENT_REVIEW_REQUIRED;
            case ERROR -> ErrorCode.SAFETY_SERVICE_UNAVAILABLE;
            case PASS -> throw new IllegalArgumentException("PASS is not rejected");
        };
    }
}
