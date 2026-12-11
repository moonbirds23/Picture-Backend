package com.moonbird.picturebackend.mq;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static com.moonbird.picturebackend.mq.PictureEventConstants.*;

/**
 * Declares durable RabbitMQ exchanges, business queues, TTL retry queues, and dead-letter queue.
 */
@Configuration
@ConditionalOnProperty(prefix = "app.mq", name = "enabled", havingValue = "true")
public class RabbitMqTopologyConfig {

    @Bean
    public TopicExchange pictureEventsExchange() {
        return new TopicExchange(EXCHANGE, true, false);
    }

    @Bean
    public TopicExchange pictureRetry5sExchange() {
        return new TopicExchange(RETRY_5S_EXCHANGE, true, false);
    }

    @Bean
    public TopicExchange pictureRetry30sExchange() {
        return new TopicExchange(RETRY_30S_EXCHANGE, true, false);
    }

    @Bean
    public DirectExchange pictureDlxExchange() {
        return new DirectExchange(DLX_EXCHANGE, true, false);
    }

    @Bean
    public Queue aiPictureIndexQueue() {
        return QueueBuilder.durable(QUEUE_AI_INDEX)
                .deadLetterExchange(DLX_EXCHANGE)
                .deadLetterRoutingKey(QUEUE_DLQ)
                .build();
    }

    @Bean
    public Queue aiPictureMetadataQueue() {
        return QueueBuilder.durable(QUEUE_AI_METADATA)
                .deadLetterExchange(DLX_EXCHANGE)
                .deadLetterRoutingKey(QUEUE_DLQ)
                .build();
    }

    @Bean
    public Queue coreCosCleanupQueue() {
        return QueueBuilder.durable(QUEUE_CORE_COS_CLEANUP)
                .deadLetterExchange(DLX_EXCHANGE)
                .deadLetterRoutingKey(QUEUE_DLQ)
                .build();
    }

    @Bean
    public Queue pictureRetry5sQueue() {
        return QueueBuilder.durable(QUEUE_RETRY_5S)
                .ttl(5_000)
                .deadLetterExchange(EXCHANGE)
                .build();
    }

    @Bean
    public Queue pictureRetry30sQueue() {
        return QueueBuilder.durable(QUEUE_RETRY_30S)
                .ttl(30_000)
                .deadLetterExchange(EXCHANGE)
                .build();
    }

    @Bean
    public Queue pictureDlqQueue() {
        return QueueBuilder.durable(QUEUE_DLQ).build();
    }

    @Bean
    public Binding bindAiIndexUploaded(Queue aiPictureIndexQueue, TopicExchange pictureEventsExchange) {
        return BindingBuilder.bind(aiPictureIndexQueue).to(pictureEventsExchange).with(ROUTING_UPLOADED);
    }

    @Bean
    public Binding bindAiIndexUpdated(Queue aiPictureIndexQueue, TopicExchange pictureEventsExchange) {
        return BindingBuilder.bind(aiPictureIndexQueue).to(pictureEventsExchange).with(ROUTING_UPDATED);
    }

    @Bean
    public Binding bindAiMetadataVisibility(Queue aiPictureMetadataQueue, TopicExchange pictureEventsExchange) {
        return BindingBuilder.bind(aiPictureMetadataQueue).to(pictureEventsExchange).with(ROUTING_VISIBILITY_CHANGED);
    }

    @Bean
    public Binding bindAiMetadataDeleted(Queue aiPictureMetadataQueue, TopicExchange pictureEventsExchange) {
        return BindingBuilder.bind(aiPictureMetadataQueue).to(pictureEventsExchange).with(ROUTING_DELETED);
    }

    @Bean
    public Binding bindCoreCosCleanupDeleted(Queue coreCosCleanupQueue, TopicExchange pictureEventsExchange) {
        return BindingBuilder.bind(coreCosCleanupQueue).to(pictureEventsExchange).with(ROUTING_DELETED);
    }

    @Bean
    public Binding bindRetry5s(Queue pictureRetry5sQueue, TopicExchange pictureRetry5sExchange) {
        return BindingBuilder.bind(pictureRetry5sQueue).to(pictureRetry5sExchange).with("#");
    }

    @Bean
    public Binding bindRetry30s(Queue pictureRetry30sQueue, TopicExchange pictureRetry30sExchange) {
        return BindingBuilder.bind(pictureRetry30sQueue).to(pictureRetry30sExchange).with("#");
    }

    @Bean
    public Binding bindDlq(Queue pictureDlqQueue, DirectExchange pictureDlxExchange) {
        return BindingBuilder.bind(pictureDlqQueue).to(pictureDlxExchange).with(QUEUE_DLQ);
    }
}
