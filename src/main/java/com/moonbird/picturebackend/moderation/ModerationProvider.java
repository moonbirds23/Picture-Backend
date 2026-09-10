package com.moonbird.picturebackend.moderation;

public interface ModerationProvider {

    boolean supports(ModerationScene.ContentKind contentKind);

    ModerationResult moderate(ModerationRequest request);

    String providerName();
}
