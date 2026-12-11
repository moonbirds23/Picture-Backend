package com.moonbird.picturebackend.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.moonbird.picturebackend.model.vo.PictureVO;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.DefaultMessage;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PublicPictureCacheManagerTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @Test
    void l1AndL2HitsPreserveTypedPictureVoAndCacheEmptyResultsAgainstPenetration() {
        Map<String, String> redisStore = new ConcurrentHashMap<>();
        StringRedisTemplate redis = mockRedis(redisStore, new AtomicLong(1));
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        CacheProperties props = new CacheProperties();
        PublicPictureCacheManager cache = new PublicPictureCacheManager(props, redis, mapper, null, meters);

        AtomicInteger dbCalls = new AtomicInteger();
        PictureVO vo = sampleVo(101L, "sunset");
        PublicPicturePageResult expected = new PublicPicturePageResult(
                List.of(vo), 1, 20, 1, Instant.now(), 101L, false);

        // 1st call: DB fallback
        PublicPicturePageResult r1 = cache.getOrLoadPublicPage("p=1|s=20|c=nature", () -> {
            dbCalls.incrementAndGet();
            return expected;
        });
        assertThat(dbCalls.get()).isEqualTo(1);
        assertThat(r1.records().getFirst().getModerationState()).isEqualTo("PASS");

        // 2nd call: L1 Caffeine hit (0 DB, 0 extra Redis)
        PublicPicturePageResult r2 = cache.getOrLoadPublicPage("p=1|s=20|c=nature", () -> {
            dbCalls.incrementAndGet();
            return expected;
        });
        assertThat(dbCalls.get()).isEqualTo(1);
        assertThat(r2.records().getFirst().getName()).isEqualTo("sunset");

        // Clear L1 -> 3rd call hits L2 Redis and deserializes typed PictureVO strictly
        cache.invalidateAllLocal();
        PublicPicturePageResult r3 = cache.getOrLoadPublicPage("p=1|s=20|c=nature", () -> {
            dbCalls.incrementAndGet();
            return expected;
        });
        assertThat(dbCalls.get()).isEqualTo(1);
        assertThat(r3.records().getFirst()).isInstanceOf(PictureVO.class);
        assertThat(r3.records().getFirst().getModerationState()).isEqualTo("PASS");

        // Anti-penetration: empty result cached in L1 & L2 with short TTL
        AtomicInteger emptyDbCalls = new AtomicInteger();
        PublicPicturePageResult empty = new PublicPicturePageResult(List.of(), 1, 20, 0, null, null, false);
        cache.getOrLoadPublicPage("p=1|s=20|c=nonexistent", () -> {
            emptyDbCalls.incrementAndGet();
            return empty;
        });
        cache.getOrLoadPublicPage("p=1|s=20|c=nonexistent", () -> {
            emptyDbCalls.incrementAndGet();
            return empty;
        });
        assertThat(emptyDbCalls.get()).isEqualTo(1);
        assertThat(meters.counter("cache_public_picture_requests_total", "layer", "l1").count()).isEqualTo(1.0);
        assertThat(meters.counter("cache_public_picture_requests_total", "layer", "l2").count()).isEqualTo(1.0);
        assertThat(meters.counter("cache_public_picture_requests_total", "layer", "empty_hit").count()).isEqualTo(1.0);
    }

    @Test
    void singleflightCoalesces100ConcurrentColdRequestsIntoSingleDbQuery() throws Exception {
        CacheProperties props = new CacheProperties();
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        PublicPictureCacheManager cache = new PublicPictureCacheManager(props, null, mapper, null, meters);

        AtomicInteger dbCalls = new AtomicInteger();
        int threads = 100;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<PublicPicturePageResult>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return cache.getOrLoadPublicPage("hot-page-1", () -> {
                        dbCalls.incrementAndGet();
                        try { Thread.sleep(60); } catch (InterruptedException ignored) {}
                        return new PublicPicturePageResult(List.of(sampleVo(1L, "hot")), 1, 20, 1, null, null, false);
                    });
                }));
            }
            for (Future<PublicPicturePageResult> f : futures) {
                assertThat(f.get(15, TimeUnit.SECONDS).records()).hasSize(1);
            }
        }
        assertThat(dbCalls.get()).isEqualTo(1);
        assertThat(meters.counter("cache_public_picture_singleflight_coalesced_total").count())
                .isEqualTo(99.0);
    }

    @Test
    void versionBumpAndPubSubInvalidateSecondNodeImmediatelyWithoutKeysScan() {
        Map<String, String> sharedRedisStore = new ConcurrentHashMap<>();
        AtomicLong sharedVer = new AtomicLong(1);
        StringRedisTemplate redis = mockRedis(sharedRedisStore, sharedVer);

        CacheInvalidationBus busNodeA = new CacheInvalidationBus(redis);
        CacheInvalidationBus busNodeB = new CacheInvalidationBus(redis);
        // Simulate Redis Pub/Sub fanout from Node A to Node B
        doAnswer(inv -> {
            String payload = inv.getArgument(1);
            busNodeB.onMessage(new DefaultMessage(
                    CacheInvalidationBus.CHANNEL.getBytes(StandardCharsets.UTF_8),
                    payload.getBytes(StandardCharsets.UTF_8)), null);
            return null;
        }).when(redis).convertAndSend(eq(CacheInvalidationBus.CHANNEL), anyString());

        CacheProperties props = new CacheProperties();
        PublicPictureCacheManager nodeA = new PublicPictureCacheManager(props, redis, mapper, busNodeA, null);
        PublicPictureCacheManager nodeB = new PublicPictureCacheManager(props, redis, mapper, busNodeB, null);

        AtomicInteger dbVersion = new AtomicInteger(1);
        var before = nodeB.getOrLoadPublicPage("p=1|s=20", () ->
                new PublicPicturePageResult(List.of(sampleVo(1L, "v" + dbVersion.get())), 1, 20, 1, null, null, false));
        assertThat(before.records().getFirst().getName()).isEqualTo("v1");

        // Admin approves a new picture on Node A -> bumps version + Pub/Sub notifies Node B
        dbVersion.set(2);
        nodeA.evictPublicGalleryAfterCommit();

        assertThat(nodeA.currentLocalPublicVersion()).isEqualTo(2L);
        assertThat(nodeB.currentLocalPublicVersion()).isEqualTo(2L);

        var after = nodeB.getOrLoadPublicPage("p=1|s=20", () ->
                new PublicPicturePageResult(List.of(sampleVo(1L, "v" + dbVersion.get())), 1, 20, 1, null, null, false));
        assertThat(after.records().getFirst().getName()).isEqualTo("v2");
    }

    @Test
    void redisOutageDegradesGracefullyToDatabase() {
        StringRedisTemplate brokenRedis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(brokenRedis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenThrow(new RuntimeException("Redis connection refused"));
        when(ops.setIfAbsent(anyString(), anyString(), any())).thenThrow(new RuntimeException("Redis down"));

        PublicPictureCacheManager cache = new PublicPictureCacheManager(
                new CacheProperties(), brokenRedis, mapper, null, null);
        var res = cache.getOrLoadPublicPage("p=1|s=20", () ->
                new PublicPicturePageResult(List.of(sampleVo(9L, "fallback")), 1, 20, 1, null, null, false));
        assertThat(res.records().getFirst().getName()).isEqualTo("fallback");
    }

    private static PictureVO sampleVo(Long id, String name) {
        PictureVO vo = new PictureVO();
        vo.setId(id);
        vo.setName(name);
        vo.setVisibility("PUBLIC");
        vo.setReviewState("APPROVED");
        vo.setModerationState("PASS");
        vo.setUrl("/api/v1/pictures/" + id + "/content");
        vo.setThumbnailUrl("/api/v1/pictures/" + id + "/thumbnail");
        return vo;
    }

    @SuppressWarnings("unchecked")
    private static StringRedisTemplate mockRedis(Map<String, String> store, AtomicLong versionCounter) {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenAnswer(inv -> store.get(inv.getArgument(0)));
        doAnswer(inv -> {
            store.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(ops).set(anyString(), anyString(), any());
        when(ops.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        when(ops.increment(PublicPictureCacheManager.VERSION_KEY)).thenAnswer(inv -> {
            long next = versionCounter.incrementAndGet();
            store.put(PublicPictureCacheManager.VERSION_KEY, String.valueOf(next));
            return next;
        });
        return redis;
    }
}
