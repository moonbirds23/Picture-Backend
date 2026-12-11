package com.moonbird.picturebackend.mq;

import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.moonbird.picturebackend.mq.PictureEventConstants.*;

/**
 * Multi-instance safe Outbox relay job.
 *
 * <p>Uses PostgreSQL {@code FOR UPDATE SKIP LOCKED} inside a short lease transaction, publishes to
 * RabbitMQ with Publisher Confirms + Mandatory Returns, and only marks {@code SENT} once broker
 * persistence is confirmed.</p>
 */
@Component
@ConditionalOnProperty(prefix = "app.mq", name = "enabled", havingValue = "true")
@Slf4j
public class OutboxRelayJob {

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final RabbitTemplate rabbitTemplate;
    private final int batchSize;
    private final int maxRetries;

    public OutboxRelayJob(JdbcTemplate jdbcTemplate,
                          TransactionTemplate transactionTemplate,
                          RabbitTemplate rabbitTemplate,
                          @Value("${app.mq.outbox-batch-size:100}") int batchSize,
                          @Value("${app.mq.outbox-max-retries:5}") int maxRetries) {
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = transactionTemplate;
        this.rabbitTemplate = rabbitTemplate;
        this.batchSize = Math.max(1, batchSize);
        this.maxRetries = Math.max(1, maxRetries);
    }

    @Scheduled(fixedDelayString = "${app.mq.outbox-poll-ms:1000}")
    public void relayScheduled() {
        relayDueBatch();
    }

    /**
     * Claims up to {@code batchSize} pending due rows and relays them with broker confirm.
     *
     * @return number of events confirmed SENT in this batch
     */
    public int relayDueBatch() {
        List<OutboxRow> rows = claimBatch();
        if (rows.isEmpty()) {
            return 0;
        }
        int sent = 0;
        for (OutboxRow row : rows) {
            if (publishAndUpdate(row)) {
                sent++;
            }
        }
        return sent;
    }

    private List<OutboxRow> claimBatch() {
        // Defer next_retry_at by a short lease window (30s) inside FOR UPDATE SKIP LOCKED so
        // concurrent instances never pick up the same row while broker confirms are in flight.
        List<OutboxRow> claimed = transactionTemplate.execute(status -> jdbcTemplate.query("""
                WITH due AS (
                    SELECT id
                    FROM core.outbox_event
                    WHERE status = 'PENDING' AND next_retry_at <= NOW()
                    ORDER BY next_retry_at, id
                    FOR UPDATE SKIP LOCKED
                    LIMIT ?
                )
                UPDATE core.outbox_event e
                SET next_retry_at = NOW() + INTERVAL '30 seconds',
                    updated_at = NOW()
                FROM due
                WHERE e.id = due.id
                RETURNING e.id, e.event_id, e.event_type, e.payload::text AS payload_text,
                          e.traceparent, e.retry_count
                """, (rs, rowNum) -> new OutboxRow(
                rs.getLong("id"),
                rs.getObject("event_id", UUID.class),
                rs.getString("event_type"),
                rs.getString("payload_text"),
                rs.getString("traceparent"),
                rs.getInt("retry_count")
        ), batchSize));
        return claimed == null ? List.of() : claimed;
    }

    private boolean publishAndUpdate(OutboxRow row) {
        try {
            CorrelationData correlation = new CorrelationData(row.eventId().toString());
            var builder = MessageBuilder
                    .withBody(row.payloadJson().getBytes(StandardCharsets.UTF_8))
                    .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                    .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                    .setMessageId(row.eventId().toString())
                    .setHeader(HEADER_EVENT_ID, row.eventId().toString())
                    .setHeader(HEADER_EVENT_TYPE, row.eventType())
                    .setHeader(HEADER_RETRY_COUNT, 0)
                    .setHeader(HEADER_ORIGINAL_ROUTING_KEY, row.eventType());
            if (row.traceparent() != null && !row.traceparent().isBlank()) {
                builder.setHeader(HEADER_TRACEPARENT, row.traceparent());
            }
            Message message = builder.build();

            rabbitTemplate.convertAndSend(EXCHANGE, row.eventType(), message, correlation);
            CorrelationData.Confirm confirm = correlation.getFuture().get(5, TimeUnit.SECONDS);
            if (confirm != null && confirm.isAck() && correlation.getReturned() == null) {
                markSent(row.id());
                return true;
            }
            String reason = correlation.getReturned() != null
                    ? "Unroutable message: " + correlation.getReturned().getReplyText()
                    : (confirm == null ? "Null publisher confirm" : "Broker NACK: " + confirm.getReason());
            markRetryOrDead(row, reason);
            return false;
        } catch (Exception failure) {
            markRetryOrDead(row, failure.getClass().getSimpleName() + ": " + failure.getMessage());
            return false;
        }
    }

    private void markSent(long id) {
        jdbcTemplate.update("""
                UPDATE core.outbox_event
                SET status = 'SENT', last_error = NULL, updated_at = NOW()
                WHERE id = ?
                """, id);
    }

    private void markRetryOrDead(OutboxRow row, String error) {
        int nextRetry = row.retryCount() + 1;
        String truncated = error == null ? "unknown" : error.substring(0, Math.min(error.length(), 1000));
        if (nextRetry >= maxRetries) {
            jdbcTemplate.update("""
                    UPDATE core.outbox_event
                    SET status = 'DEAD', retry_count = ?, last_error = ?, updated_at = NOW()
                    WHERE id = ?
                    """, nextRetry, truncated, row.id());
            log.error("[OutboxRelay] event moved to DEAD id={} eventId={} type={} error={}",
                    row.id(), row.eventId(), row.eventType(), truncated);
        } else {
            int backoffSeconds = Math.min(300, (1 << Math.min(nextRetry, 8)) * 2);
            jdbcTemplate.update("""
                    UPDATE core.outbox_event
                    SET status = 'PENDING',
                        retry_count = ?,
                        next_retry_at = NOW() + (? * INTERVAL '1 second'),
                        last_error = ?,
                        updated_at = NOW()
                    WHERE id = ?
                    """, nextRetry, backoffSeconds, truncated, row.id());
            log.warn("[OutboxRelay] relay retry scheduled id={} eventId={} retry={} backoffSec={} error={}",
                    row.id(), row.eventId(), nextRetry, backoffSeconds, truncated);
        }
    }

    private record OutboxRow(long id, UUID eventId, String eventType,
                             String payloadJson, String traceparent, int retryCount) {}
}
