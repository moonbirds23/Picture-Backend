package com.moonbird.picturebackend;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.moonbird.picturebackend.manager.CosManager;
import com.moonbird.picturebackend.manager.upload.FilePictureUpload;
import com.moonbird.picturebackend.model.entity.Picture;
import com.moonbird.picturebackend.moderation.ContentModerationService;
import com.moonbird.picturebackend.mq.OutboxRelayJob;
import com.moonbird.picturebackend.mq.PictureEventConstants;
import com.moonbird.picturebackend.mq.PictureEventPayload;
import com.moonbird.picturebackend.mq.PictureOutboxService;
import com.qcloud.cos.COSClient;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Live PostgreSQL 16 + RabbitMQ 3.13 reliability integration test for the Core Transactional Outbox.
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=true",
        "app.mq.enabled=true",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "RUN_MQ_INTEGRATION_TESTS", matches = "true")
@Import(PostgresCoreIntegrationTest.InMemorySaTokenConfig.class)
class OutboxRabbitMqReliabilityIT {

    @MockitoBean private COSClient cosClient;
    @MockitoBean private FilePictureUpload uploader;
    @MockitoBean private ContentModerationService moderation;
    @MockitoBean private CosManager cosManager;

    @Resource private PictureOutboxService outboxService;
    @Resource private OutboxRelayJob relayJob;
    @Resource private RabbitTemplate rabbitTemplate;
    @Resource private RabbitAdmin rabbitAdmin;
    @Resource private JdbcTemplate jdbcTemplate;
    @Resource private ObjectMapper objectMapper;

    private final List<UUID> createdEventIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (UUID id : createdEventIds) {
            jdbcTemplate.update("DELETE FROM core.outbox_event WHERE event_id = ?", id);
        }
        createdEventIds.clear();
        rabbitAdmin.purgeQueue(PictureEventConstants.QUEUE_AI_INDEX, true);
        rabbitAdmin.purgeQueue(PictureEventConstants.QUEUE_AI_METADATA, true);
        rabbitAdmin.purgeQueue(PictureEventConstants.QUEUE_CORE_COS_CLEANUP, true);
    }

    @Test
    void outboxRelaysWithPublisherConfirmAndSupportsDeadReplay() throws Exception {
        rabbitAdmin.purgeQueue(PictureEventConstants.QUEUE_AI_INDEX, true);

        Picture pic = new Picture();
        pic.setId(90001L);
        pic.setOwnerUserId(1L);
        pic.setVisibility("PRIVATE");
        pic.setReviewState("NOT_SUBMITTED");
        pic.setModerationState("PASS");
        pic.setResourceVersion(1L);

        UUID eventId = outboxService.recordEvent(PictureEventConstants.ROUTING_UPLOADED, pic, List.of());
        createdEventIds.add(eventId);

        int relayed = relayJob.relayDueBatch();
        assertThat(relayed).isGreaterThanOrEqualTo(1);

        String status = jdbcTemplate.queryForObject(
                "SELECT status FROM core.outbox_event WHERE event_id = ?", String.class, eventId);
        assertThat(status).isEqualTo("SENT");

        Message received = rabbitTemplate.receive(PictureEventConstants.QUEUE_AI_INDEX, 5_000);
        assertThat(received).isNotNull();
        assertThat(received.getMessageProperties().getHeader(PictureEventConstants.HEADER_EVENT_ID).toString())
                .isEqualTo(eventId.toString());
        PictureEventPayload payload = objectMapper.readValue(received.getBody(), PictureEventPayload.class);
        assertThat(payload.pictureId()).isEqualTo(90001L);
        assertThat(payload.sourceVersion()).isEqualTo(1L);

        // Simulate DEAD outbox row and verify admin replay re-delivers cleanly.
        Long outboxId = jdbcTemplate.queryForObject(
                "SELECT id FROM core.outbox_event WHERE event_id = ?", Long.class, eventId);
        jdbcTemplate.update("UPDATE core.outbox_event SET status = 'DEAD', retry_count = 5, last_error = 'simulated outage' WHERE id = ?", outboxId);

        outboxService.replayEvent(outboxId);
        assertThat(relayJob.relayDueBatch()).isGreaterThanOrEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM core.outbox_event WHERE id = ?", String.class, outboxId)).isEqualTo("SENT");
        Message replayed = rabbitTemplate.receive(PictureEventConstants.QUEUE_AI_INDEX, 5_000);
        assertThat(replayed).isNotNull();
    }

    @Test
    void deletedEventRoutesToBothAiMetadataAndCoreCosCleanupQueues() throws Exception {
        rabbitAdmin.purgeQueue(PictureEventConstants.QUEUE_AI_METADATA, true);
        rabbitAdmin.purgeQueue(PictureEventConstants.QUEUE_CORE_COS_CLEANUP, true);

        Picture pic = new Picture();
        pic.setId(90002L);
        pic.setOwnerUserId(2L);
        pic.setVisibility("PUBLIC");
        pic.setReviewState("APPROVED");
        pic.setModerationState("PASS");
        pic.setResourceVersion(2L);

        UUID eventId = outboxService.recordEvent(
                PictureEventConstants.ROUTING_DELETED, pic, List.of("picture/2/x.png", "picture/2/x.png.thumbnail.webp"));
        createdEventIds.add(eventId);

        assertThat(relayJob.relayDueBatch()).isGreaterThanOrEqualTo(1);

        Message aiMsg = rabbitTemplate.receive(PictureEventConstants.QUEUE_AI_METADATA, 5_000);
        Message cosMsg = rabbitTemplate.receive(PictureEventConstants.QUEUE_CORE_COS_CLEANUP, 5_000);
        assertThat(aiMsg).isNotNull();
        assertThat(cosMsg).isNotNull();

        PictureEventPayload cosPayload = objectMapper.readValue(cosMsg.getBody(), PictureEventPayload.class);
        assertThat(cosPayload.objectKeys()).containsExactly("picture/2/x.png", "picture/2/x.png.thumbnail.webp");
    }
}
