package com.moonbird.picturebackend.moderation;

/** Provider-independent moderation outcome. Only PASS permits continuation. */
public enum ModerationDecision {
    PASS,
    REVIEW,
    BLOCK,
    ERROR;

    public boolean allowsProceeding() {
        return this == PASS;
    }
}
