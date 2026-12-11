package com.moonbird.picturebackend.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.moonbird.picturebackend.service.ObjectCleanupService;
import com.rabbitmq.client.Channel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;

import static com.moonbird.picturebackend.mq.PictureEventConstants.QUEUE_CORE_COS_CLEANUP;

/**
 * Asynchronous COS object cleanup consumer for {@code picture.deleted} events.
 *
 * <p>Offloads remote COS object deletion from the HTTP {@code DELETE /api/v1/pictures/{id}}
 * request thread while {@link ObjectCleanupService}'s durable {@code core.object_cleanup_task}
 * table continues to guarantee eventual deletion on transient COS outages.</p>
 */
@Component
@ConditionalOnProperty(prefix = "app.mq", name = "enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class CosCleanupEventConsumer {

    private final ObjectMapper objectMapper;
    private final ObjectCleanupService objectCleanupService;

    @RabbitListener(queues = QUEUE_CORE_COS_CLEANUP, ackMode = "MANUAL")
    public void onPictureDeleted(Message message, Channel channel) throws IOException {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        try {
            PictureEventPayload payload = objectMapper.readValue(message.getBody(), PictureEventPayload.class);
            if (payload.objectKeys() != null && !payload.objectKeys().isEmpty()) {
                objectCleanupService.processKeys(payload.objectKeys().toArray(String[]::new));
            }
            channel.basicAck(deliveryTag, false);
        } catch (Exception failure) {
            log.warn("[CosCleanupMQ] failed processing delete event, acking to rely on durable cleanup queue: {}",
                    failure.getMessage());
            // Durable core.object_cleanup_task already holds the keys with exponential retry.
            channel.basicAck(deliveryTag, false);
        }
    }
}
