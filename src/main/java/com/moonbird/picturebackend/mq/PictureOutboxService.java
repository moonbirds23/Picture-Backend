package com.moonbird.picturebackend.mq;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import com.moonbird.picturebackend.model.entity.Picture;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Transactional Outbox writer and admin replay service.
 *
 * <p>Every {@link #recordEvent} call runs inside the caller's existing database transaction so
 * business mutations and outbox persistence commit or roll back atomically.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PictureOutboxService {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public UUID recordEvent(String eventType, Picture picture, List<String> objectKeys) {
        if (picture == null || picture.getId() == null) {
            return null;
        }
        UUID eventId = UUID.randomUUID();
        long version = picture.getResourceVersion() == null ? 1L : picture.getResourceVersion();
        List<String> safeKeys = objectKeys == null ? List.of() : objectKeys.stream()
                .filter(k -> k != null && !k.isBlank())
                .distinct()
                .toList();
        PictureEventPayload payload = new PictureEventPayload(
                eventId,
                eventType,
                picture.getId(),
                picture.getOwnerUserId(),
                picture.getSpaceId(),
                picture.getVisibility(),
                picture.getReviewState(),
                picture.getModerationState(),
                version,
                safeKeys,
                Instant.now()
        );
        String payloadJson;
        try {
            payloadJson = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "序列化 Outbox 事件失败");
        }
        String traceparent = currentTraceparent();
        jdbcTemplate.update("""
                INSERT INTO core.outbox_event
                    (event_id, event_type, aggregate_id, source_version, payload, traceparent, status, retry_count, next_retry_at)
                VALUES (?, ?, ?, ?, ?::jsonb, ?, 'PENDING', 0, NOW())
                """, eventId, eventType, picture.getId(), version, payloadJson, traceparent);
        log.debug("[Outbox] recorded eventId={} type={} pictureId={} version={}",
                eventId, eventType, picture.getId(), version);
        return eventId;
    }

    public Map<String, Object> listEvents(String status, int page, int pageSize) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, pageSize), 100);
        String where = "1=1";
        List<Object> args = new ArrayList<>();
        if (status != null && !status.isBlank()) {
            String normalized = status.trim().toUpperCase();
            ThrowUtils.throwIf(!List.of("PENDING", "SENT", "DEAD").contains(normalized),
                    ErrorCode.PARAMS_ERROR, "非法 outbox 状态");
            where += " AND status = ?";
            args.add(normalized);
        }
        Long total = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM core.outbox_event WHERE " + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(safeSize);
        pageArgs.add((long) (safePage - 1) * safeSize);
        List<Map<String, Object>> records = jdbcTemplate.queryForList(
                "SELECT id, event_id, event_type, aggregate_id, source_version, status, retry_count,"
                        + " next_retry_at, last_error, traceparent, created_at, updated_at"
                        + " FROM core.outbox_event WHERE " + where
                        + " ORDER BY id DESC LIMIT ? OFFSET ?",
                pageArgs.toArray());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("records", records);
        result.put("page", safePage);
        result.put("pageSize", safeSize);
        result.put("total", total == null ? 0L : total);
        return result;
    }

    @Transactional
    public Map<String, Object> replayEvent(long outboxId) {
        int updated = jdbcTemplate.update("""
                UPDATE core.outbox_event
                SET status = 'PENDING',
                    retry_count = 0,
                    next_retry_at = NOW(),
                    last_error = NULL,
                    updated_at = NOW()
                WHERE id = ?
                """, outboxId);
        ThrowUtils.throwIf(updated == 0, ErrorCode.NOT_FOUND_ERROR, "Outbox 事件不存在");
        return jdbcTemplate.queryForMap("""
                SELECT id, event_id, event_type, aggregate_id, source_version, status, retry_count, next_retry_at
                FROM core.outbox_event WHERE id = ?
                """, outboxId);
    }

    static String currentTraceparent() {
        SpanContext ctx = Span.current().getSpanContext();
        if (ctx != null && ctx.isValid()) {
            String flags = ctx.isSampled() ? "01" : "00";
            return "00-" + ctx.getTraceId() + "-" + ctx.getSpanId() + "-" + flags;
        }
        return null;
    }
}
