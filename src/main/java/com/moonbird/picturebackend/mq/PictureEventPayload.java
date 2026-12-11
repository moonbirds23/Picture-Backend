package com.moonbird.picturebackend.mq;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Event payload persisted in {@code core.outbox_event} and published to RabbitMQ.
 *
 * <p>Security invariant: NEVER includes user Bearer tokens, raw image bytes/Base64, or prompts.</p>
 */
public record PictureEventPayload(
        UUID eventId,
        String eventType,
        Long pictureId,
        Long ownerUserId,
        Long spaceId,
        String visibility,
        String reviewStatus,
        String moderationState,
        Long sourceVersion,
        List<String> objectKeys,
        Instant occurredAt
) {}
