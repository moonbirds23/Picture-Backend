package com.moonbird.picturebackend.cache;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Redis DB 0 Pub/Sub invalidation bus broadcasting O(1) logical version bumps, single-picture
 * detail evictions, and user identity revocation evictions across all application instances.
 */
@Component
@Slf4j
public class CacheInvalidationBus implements MessageListener {

    public static final String CHANNEL = "channel:cache:invalidate";
    public static final String PREFIX_PUBLIC_VER = "PUBLIC_VER:";
    public static final String PREFIX_DETAIL = "DETAIL:";
    public static final String PREFIX_IDENTITY = "IDENTITY:";

    private final StringRedisTemplate redisTemplate;
    private final List<Consumer<Long>> publicVersionListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<Long>> detailEvictListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<Long>> identityEvictListeners = new CopyOnWriteArrayList<>();

    public CacheInvalidationBus(@Autowired(required = false) StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public void onPublicVersion(Consumer<Long> listener) {
        publicVersionListeners.add(listener);
    }

    public void onDetailEvict(Consumer<Long> listener) {
        detailEvictListeners.add(listener);
    }

    public void onIdentityEvict(Consumer<Long> listener) {
        identityEvictListeners.add(listener);
    }

    public void publishPublicVersion(long newVersion) {
        publish(PREFIX_PUBLIC_VER + newVersion);
    }

    public void publishDetailEvict(long pictureId) {
        publish(PREFIX_DETAIL + pictureId);
    }

    public void publishIdentityEvict(long userId) {
        publish(PREFIX_IDENTITY + userId);
    }

    private void publish(String payload) {
        if (redisTemplate == null) {
            return;
        }
        try {
            redisTemplate.convertAndSend(CHANNEL, payload);
        } catch (RuntimeException failure) {
            log.warn("[CacheBus] Redis Pub/Sub publish failed payload={}: {}",
                    payload, failure.getClass().getSimpleName());
        }
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        if (message == null || message.getBody() == null) {
            return;
        }
        String payload = new String(message.getBody(), StandardCharsets.UTF_8).trim();
        try {
            if (payload.startsWith(PREFIX_PUBLIC_VER)) {
                long ver = Long.parseLong(payload.substring(PREFIX_PUBLIC_VER.length()));
                publicVersionListeners.forEach(l -> l.accept(ver));
            } else if (payload.startsWith(PREFIX_DETAIL)) {
                long pictureId = Long.parseLong(payload.substring(PREFIX_DETAIL.length()));
                detailEvictListeners.forEach(l -> l.accept(pictureId));
            } else if (payload.startsWith(PREFIX_IDENTITY)) {
                long userId = Long.parseLong(payload.substring(PREFIX_IDENTITY.length()));
                identityEvictListeners.forEach(l -> l.accept(userId));
            }
        } catch (RuntimeException parseError) {
            log.warn("[CacheBus] ignoring malformed invalidation payload={}", payload);
        }
    }

    @Configuration
    @ConditionalOnProperty(prefix = "app.cache", name = "pubsub-enabled", havingValue = "true", matchIfMissing = true)
    static class PubSubSubscriberConfig {

        @Bean
        public RedisMessageListenerContainer cacheInvalidationListenerContainer(
                RedisConnectionFactory connectionFactory,
                CacheInvalidationBus invalidationBus) {
            RedisMessageListenerContainer container = new RedisMessageListenerContainer();
            container.setConnectionFactory(connectionFactory);
            container.addMessageListener(invalidationBus, new ChannelTopic(CHANNEL));
            return container;
        }
    }
}
