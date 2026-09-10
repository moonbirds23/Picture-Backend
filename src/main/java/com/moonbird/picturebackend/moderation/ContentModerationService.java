package com.moonbird.picturebackend.moderation;

public interface ContentModerationService {
    ModerationAssessment assess(ModerationRequest request);

    ModerationAssessment assessAndRecord(ModerationRequest request);

    ModerationAssessment assessTextIdempotent(ModerationRequest request, String idempotencyKey);

    void bindPictureFact(ModerationRequest unboundRequest, long pictureId, long resourceVersion,
                         ModerationAssessment assessment);

    String policyVersion();
}
