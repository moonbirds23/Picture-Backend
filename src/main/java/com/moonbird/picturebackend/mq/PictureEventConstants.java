package com.moonbird.picturebackend.mq;

/**
 * Shared RabbitMQ topology and header constants for asynchronous picture lifecycle eventing.
 */
public final class PictureEventConstants {

    private PictureEventConstants() {}

    public static final String EXCHANGE = "picture.events.exchange";
    public static final String RETRY_5S_EXCHANGE = "picture.retry.5s.exchange";
    public static final String RETRY_30S_EXCHANGE = "picture.retry.30s.exchange";
    public static final String DLX_EXCHANGE = "picture.dlx.exchange";

    public static final String ROUTING_UPLOADED = "picture.uploaded";
    public static final String ROUTING_UPDATED = "picture.updated";
    public static final String ROUTING_VISIBILITY_CHANGED = "picture.visibility.changed";
    public static final String ROUTING_DELETED = "picture.deleted";

    public static final String QUEUE_AI_INDEX = "ai.picture.index.queue";
    public static final String QUEUE_AI_METADATA = "ai.picture.metadata.queue";
    public static final String QUEUE_CORE_COS_CLEANUP = "core.cos.cleanup.queue";

    public static final String QUEUE_RETRY_5S = "picture.retry.5s.queue";
    public static final String QUEUE_RETRY_30S = "picture.retry.30s.queue";
    public static final String QUEUE_DLQ = "picture.dlq.queue";

    public static final String HEADER_EVENT_ID = "X-Event-Id";
    public static final String HEADER_EVENT_TYPE = "X-Event-Type";
    public static final String HEADER_RETRY_COUNT = "X-Retry-Count";
    public static final String HEADER_ORIGINAL_ROUTING_KEY = "X-Original-Routing-Key";
    public static final String HEADER_TRACEPARENT = "traceparent";
    public static final String HEADER_LAST_ERROR = "X-Last-Error";

    public static final String SYSTEM_PRINCIPAL_AI_INDEXER = "ai-indexer";
}
