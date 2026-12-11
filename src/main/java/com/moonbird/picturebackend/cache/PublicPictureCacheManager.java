package com.moonbird.picturebackend.cache;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.moonbird.picturebackend.model.vo.PictureVO;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Production multi-level cache for public gallery queries and single-picture details.
 *
 * <ul>
 *   <li><b>L1</b>: Caffeine local cache (2000 entries, 45s TTL)</li>
 *   <li><b>L2</b>: Redis DB 0 (300s + 0~60s random jitter anti-avalanche)</li>
 *   <li><b>Anti-penetration</b>: short 30s empty-result sentinel</li>
 *   <li><b>Anti-breakdown</b>: JVM-local Singleflight + short Redis NX distributed lock</li>
 *   <li><b>O(1) multi-instance consistency</b>: logical version key {@code cache:public:pic:ver}
 *       bumped via atomic {@code INCR} after DB commit + Redis Pub/Sub broadcast (zero KEYS/SCAN)</li>
 * </ul>
 */
@Service
@Slf4j
public class PublicPictureCacheManager {

    public static final String VERSION_KEY = "cache:public:pic:ver";
    private static final String PUBLIC_KEY_PREFIX = "pic:pub:v";
    private static final String DETAIL_KEY_PREFIX = "pic:detail:";
    private static final String LOCK_KEY_PREFIX = "lock:cache:rebuild:";
    private static final String EMPTY_SENTINEL = "__EMPTY__";

    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    private final CacheProperties properties;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final CacheInvalidationBus invalidationBus;
    private final MeterRegistry meterRegistry;

    private final Cache<String, PublicPicturePageResult> l1PublicPages;
    private final Cache<Long, PictureVO> l1Details;
    private final ConcurrentHashMap<String, CompletableFuture<PublicPicturePageResult>> inFlight =
            new ConcurrentHashMap<>();
    private final AtomicLong localPublicVersion = new AtomicLong(1L);

    public PublicPictureCacheManager(
            CacheProperties properties,
            @Autowired(required = false) StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            @Autowired(required = false) CacheInvalidationBus invalidationBus,
            @Autowired(required = false) MeterRegistry meterRegistry) {
        this.properties = properties;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.invalidationBus = invalidationBus;
        this.meterRegistry = meterRegistry;

        this.l1PublicPages = Caffeine.newBuilder()
                .maximumSize(Math.max(100L, properties.getL1MaxSize()))
                .expireAfterWrite(Duration.ofSeconds(Math.max(5L, properties.getL1TtlSeconds())))
                .build();
        this.l1Details = Caffeine.newBuilder()
                .maximumSize(Math.max(100L, properties.getL1MaxSize()))
                .expireAfterWrite(Duration.ofSeconds(Math.max(5L, properties.getL1TtlSeconds())))
                .build();

        if (invalidationBus != null) {
            invalidationBus.onPublicVersion(this::applyRemotePublicVersion);
            invalidationBus.onDetailEvict(this::evictLocalDetail);
        }
    }

    public PublicPicturePageResult getOrLoadPublicPage(String querySignature,
                                                       Supplier<PublicPicturePageResult> dbLoader) {
        String mode = properties.getMode() == null ? "multi-level" : properties.getMode().trim().toLowerCase();
        if ("none".equals(mode)) {
            incrementMetric("bypass");
            return dbLoader.get();
        }
        boolean useL1 = !"redis-only".equals(mode);
        long ver = resolvePublicVersion();
        String cacheKey = PUBLIC_KEY_PREFIX + ver + ":" + sha256Short(querySignature);

        // 1. L1 Caffeine lookup
        if (useL1) {
            PublicPicturePageResult l1Hit = l1PublicPages.getIfPresent(cacheKey);
            if (l1Hit != null) {
                incrementMetric(l1Hit.isEmpty() ? "empty_hit" : "l1");
                return l1Hit;
            }
        }

        // 2. L2 Redis lookup
        PublicPicturePageResult l2Hit = readFromRedis(cacheKey);
        if (l2Hit != null) {
            if (useL1) {
                l1PublicPages.put(cacheKey, l2Hit);
            }
            incrementMetric(l2Hit.isEmpty() ? "empty_hit" : "l2");
            return l2Hit;
        }

        // 3. JVM-local Singleflight coalescing (anti-breakdown: N concurrent threads -> 1 DB fallback)
        CompletableFuture<PublicPicturePageResult> created = new CompletableFuture<>();
        CompletableFuture<PublicPicturePageResult> existing = inFlight.putIfAbsent(cacheKey, created);
        if (existing != null) {
            incrementSingleflightMetric();
            try {
                return existing.join();
            } catch (CompletionException ce) {
                if (ce.getCause() instanceof RuntimeException re) throw re;
                throw ce;
            }
        }

        try {
            PublicPicturePageResult loaded = loadWithDistributedGuard(cacheKey, useL1, dbLoader);
            created.complete(loaded);
            return loaded;
        } catch (Throwable failure) {
            created.completeExceptionally(failure);
            if (failure instanceof RuntimeException re) throw re;
            throw new RuntimeException(failure);
        } finally {
            inFlight.remove(cacheKey, created);
        }
    }

    public PictureVO getOrLoadDetail(Long pictureId, Supplier<PictureVO> dbLoader) {
        if (pictureId == null || "none".equalsIgnoreCase(properties.getMode())) {
            return dbLoader.get();
        }
        boolean useL1 = !"redis-only".equalsIgnoreCase(properties.getMode());
        if (useL1) {
            PictureVO l1 = l1Details.getIfPresent(pictureId);
            if (l1 != null) return l1;
        }
        String key = DETAIL_KEY_PREFIX + pictureId;
        if (redisTemplate != null) {
            try {
                String raw = redisTemplate.opsForValue().get(key);
                if (EMPTY_SENTINEL.equals(raw)) return null;
                if (raw != null) {
                    PictureVO l2 = objectMapper.readValue(raw, PictureVO.class);
                    if (useL1) l1Details.put(pictureId, l2);
                    return l2;
                }
            } catch (Exception ignored) {
                // Graceful fallback to DB.
            }
        }
        PictureVO loaded = dbLoader.get();
        if (loaded == null) {
            writeRedisQuietly(key, EMPTY_SENTINEL, properties.getEmptyTtlSeconds());
            return null;
        }
        if (useL1) l1Details.put(pictureId, loaded);
        try {
            writeRedisQuietly(key, objectMapper.writeValueAsString(loaded), jitteredTtlSeconds());
        } catch (JsonProcessingException ignored) {
        }
        return loaded;
    }

    /**
     * Bumps the global public gallery logical version after DB commit and broadcasts via Pub/Sub.
     */
    public void evictPublicGalleryAfterCommit() {
        runAfterCommit(this::bumpPublicVersionNow);
    }

    /**
     * Evicts a single picture detail entry from Redis and broadcasts L1 eviction after DB commit.
     */
    public void evictPictureDetailAfterCommit(Long pictureId) {
        if (pictureId == null) return;
        runAfterCommit(() -> evictDetailNow(pictureId));
    }

    public long currentLocalPublicVersion() {
        return localPublicVersion.get();
    }

    public void invalidateAllLocal() {
        l1PublicPages.invalidateAll();
        l1Details.invalidateAll();
    }

    void bumpPublicVersionNow() {
        long nextVer = localPublicVersion.incrementAndGet();
        if (redisTemplate != null) {
            try {
                Long incremented = redisTemplate.opsForValue().increment(VERSION_KEY);
                if (incremented != null) {
                    nextVer = incremented;
                    localPublicVersion.accumulateAndGet(incremented, Math::max);
                }
            } catch (RuntimeException failure) {
                log.warn("[PublicCache] Redis INCR {} failed: {}", VERSION_KEY, failure.getClass().getSimpleName());
            }
        }
        l1PublicPages.invalidateAll();
        if (invalidationBus != null) {
            invalidationBus.publishPublicVersion(nextVer);
        }
    }

    void evictDetailNow(Long pictureId) {
        l1Details.invalidate(pictureId);
        if (redisTemplate != null) {
            try {
                redisTemplate.delete(DETAIL_KEY_PREFIX + pictureId);
            } catch (RuntimeException failure) {
                log.warn("[PublicCache] Redis DEL detail failed pictureId={}: {}",
                        pictureId, failure.getClass().getSimpleName());
            }
        }
        if (invalidationBus != null) {
            invalidationBus.publishDetailEvict(pictureId);
        }
    }

    private void applyRemotePublicVersion(long remoteVersion) {
        long prev = localPublicVersion.getAndAccumulate(remoteVersion, Math::max);
        if (remoteVersion > prev) {
            l1PublicPages.invalidateAll();
        }
    }

    private void evictLocalDetail(long pictureId) {
        l1Details.invalidate(pictureId);
    }

    private PublicPicturePageResult loadWithDistributedGuard(String cacheKey,
                                                             boolean useL1,
                                                             Supplier<PublicPicturePageResult> dbLoader) {
        String lockKey = LOCK_KEY_PREFIX + cacheKey;
        String lockToken = UUID.randomUUID().toString();
        boolean locked = tryAcquireDistLock(lockKey, lockToken);
        try {
            if (locked) {
                // Double-check L2 after acquiring distributed lock.
                PublicPicturePageResult secondCheck = readFromRedis(cacheKey);
                if (secondCheck != null) {
                    if (useL1) l1PublicPages.put(cacheKey, secondCheck);
                    incrementMetric(secondCheck.isEmpty() ? "empty_hit" : "l2");
                    return secondCheck;
                }
            }
            incrementMetric("db");
            PublicPicturePageResult loaded = dbLoader.get();
            if (loaded != null) {
                if (useL1) {
                    l1PublicPages.put(cacheKey, loaded);
                }
                writePageToRedis(cacheKey, loaded);
            }
            return loaded;
        } finally {
            if (locked) {
                releaseDistLock(lockKey, lockToken);
            }
        }
    }

    private long resolvePublicVersion() {
        if (redisTemplate == null) {
            return localPublicVersion.get();
        }
        // In multi-level mode with Pub/Sub enabled, localPublicVersion stays synchronized in memory
        // and only falls back to Redis if not yet hydrated; in redis-only mode, check Redis directly.
        if ("redis-only".equalsIgnoreCase(properties.getMode())) {
            try {
                String raw = redisTemplate.opsForValue().get(VERSION_KEY);
                if (raw != null) {
                    long remote = Long.parseLong(raw);
                    localPublicVersion.accumulateAndGet(remote, Math::max);
                    return remote;
                }
            } catch (Exception ignored) {
            }
        }
        return localPublicVersion.get();
    }

    private PublicPicturePageResult readFromRedis(String cacheKey) {
        if (redisTemplate == null) {
            return null;
        }
        try {
            String raw = redisTemplate.opsForValue().get(cacheKey);
            if (raw == null || raw.isBlank()) {
                return null;
            }
            return objectMapper.readValue(raw, PublicPicturePageResult.class);
        } catch (Exception failure) {
            log.warn("[PublicCache] Redis read fallback to DB key={}: {}",
                    cacheKey, failure.getClass().getSimpleName());
            return null;
        }
    }

    private void writePageToRedis(String cacheKey, PublicPicturePageResult page) {
        if (redisTemplate == null) {
            return;
        }
        long ttl = page.isEmpty() ? Math.max(5L, properties.getEmptyTtlSeconds()) : jitteredTtlSeconds();
        try {
            String json = objectMapper.writeValueAsString(page);
            writeRedisQuietly(cacheKey, json, ttl);
        } catch (JsonProcessingException failure) {
            log.warn("[PublicCache] failed serializing public page: {}", failure.getMessage());
        }
    }

    private void writeRedisQuietly(String key, String value, long ttlSeconds) {
        if (redisTemplate == null) return;
        try {
            redisTemplate.opsForValue().set(key, value, Duration.ofSeconds(Math.max(5L, ttlSeconds)));
        } catch (RuntimeException failure) {
            log.warn("[PublicCache] Redis write failed key={}: {}", key, failure.getClass().getSimpleName());
        }
    }

    private boolean tryAcquireDistLock(String lockKey, String token) {
        if (redisTemplate == null) return false;
        try {
            Boolean ok = redisTemplate.opsForValue().setIfAbsent(
                    lockKey, token, Duration.ofMillis(Math.max(500L, properties.getSingleflightLockTtlMs())));
            return Boolean.TRUE.equals(ok);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private void releaseDistLock(String lockKey, String token) {
        if (redisTemplate == null) return;
        try {
            redisTemplate.execute(UNLOCK_SCRIPT, List.of(lockKey), token);
        } catch (RuntimeException ignored) {
        }
    }

    private long jitteredTtlSeconds() {
        long base = Math.max(30L, properties.getL2TtlSeconds());
        long jitter = properties.getL2JitterSeconds() > 0
                ? ThreadLocalRandom.current().nextLong(properties.getL2JitterSeconds() + 1)
                : 0L;
        return base + jitter;
    }

    private void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private void incrementMetric(String layer) {
        if (meterRegistry != null) {
            Counter.builder("cache_public_picture_requests_total")
                    .tag("layer", layer)
                    .register(meterRegistry)
                    .increment();
        }
    }

    private void incrementSingleflightMetric() {
        if (meterRegistry != null) {
            Counter.builder("cache_public_picture_singleflight_coalesced_total")
                    .register(meterRegistry)
                    .increment();
        }
    }

    private static String sha256Short(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 12);
        } catch (Exception e) {
            return Integer.toHexString(input.hashCode());
        }
    }
}
