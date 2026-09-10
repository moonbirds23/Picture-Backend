package com.moonbird.picturebackend.moderation;

public record ModerationAssessment(ModerationResult result, String policyVersion, boolean cached) {
}
