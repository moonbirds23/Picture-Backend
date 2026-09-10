package com.moonbird.picturebackend.moderation;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * In-memory request passed to a moderation provider. Payload bytes are never part of toString(),
 * logs, or persistence; contentSha256 is the only durable content representation.
 */
public final class ModerationRequest {

    private final long actorUserId;
    private final ModerationScene scene;
    private final String subjectRef;
    private final Long pictureId;
    private final Long resourceVersion;
    private final String contentSha256;
    private final String mediaType;
    private final byte[] payload;

    public ModerationRequest(long actorUserId, ModerationScene scene, String subjectRef,
                             Long pictureId, Long resourceVersion, String contentSha256,
                             String mediaType, byte[] payload) {
        if (actorUserId <= 0) {
            throw new IllegalArgumentException("actorUserId must be positive");
        }
        this.scene = Objects.requireNonNull(scene, "scene");
        this.subjectRef = requireText(subjectRef, "subjectRef");
        this.contentSha256 = requireSha256(contentSha256);
        this.mediaType = requireText(mediaType, "mediaType");
        if (payload == null || payload.length == 0) {
            throw new IllegalArgumentException("payload must not be empty");
        }
        if (scene.contentKind() == ModerationScene.ContentKind.IMAGE
                && (pictureId == null) != (resourceVersion == null)) {
            throw new IllegalArgumentException("pictureId and resourceVersion must both be present or absent");
        }
        if (pictureId != null && (pictureId <= 0 || resourceVersion <= 0)) {
            throw new IllegalArgumentException("pictureId and resourceVersion must be positive");
        }
        this.actorUserId = actorUserId;
        this.pictureId = pictureId;
        this.resourceVersion = resourceVersion;
        this.payload = payload.clone();
    }

    public static ModerationRequest text(long actorUserId, String subjectRef, String contentSha256,
                                         String content) {
        return new ModerationRequest(actorUserId, ModerationScene.AI_PROMPT, subjectRef, null, null,
                contentSha256, "text/plain;charset=UTF-8",
                requireText(content, "content").getBytes(StandardCharsets.UTF_8));
    }

    public long actorUserId() { return actorUserId; }
    public ModerationScene scene() { return scene; }
    public String subjectRef() { return subjectRef; }
    public Long pictureId() { return pictureId; }
    public Long resourceVersion() { return resourceVersion; }
    public String contentSha256() { return contentSha256; }
    public String mediaType() { return mediaType; }
    public byte[] payload() { return payload.clone(); }

    @Override
    public String toString() {
        return "ModerationRequest[actorUserId=" + actorUserId + ", scene=" + scene
                + ", subjectRef=" + subjectRef + ", pictureId=" + pictureId
                + ", resourceVersion=" + resourceVersion + ", contentSha256=" + contentSha256
                + ", mediaType=" + mediaType + ", payload=<redacted>]";
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static String requireSha256(String value) {
        if (value == null || !value.matches("[0-9a-fA-F]{64}")) {
            throw new IllegalArgumentException("contentSha256 must be a 64-character hexadecimal value");
        }
        return value.toLowerCase(java.util.Locale.ROOT);
    }
}
