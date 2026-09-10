package com.moonbird.picturebackend.moderation;

public enum ModerationScene {
    AI_PROMPT(ContentKind.TEXT),
    GALLERY_UPLOAD(ContentKind.IMAGE),
    CONTROLLED_IMPORT(ContentKind.IMAGE),
    GENERATED_IMAGE(ContentKind.IMAGE),
    PUBLICATION(ContentKind.IMAGE);

    private final ContentKind contentKind;

    ModerationScene(ContentKind contentKind) {
        this.contentKind = contentKind;
    }

    public ContentKind contentKind() {
        return contentKind;
    }

    public enum ContentKind {
        TEXT,
        IMAGE
    }
}
