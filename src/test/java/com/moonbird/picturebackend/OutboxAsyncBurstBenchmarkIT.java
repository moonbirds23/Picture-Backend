package com.moonbird.picturebackend;

import com.moonbird.picturebackend.manager.CosManager;
import com.moonbird.picturebackend.manager.upload.FilePictureUpload;
import com.moonbird.picturebackend.model.dto.file.UploadPictureResult;
import com.moonbird.picturebackend.model.dto.picture.PictureUploadRequest;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.moderation.ContentModerationService;
import com.moonbird.picturebackend.moderation.ModerationAssessment;
import com.moonbird.picturebackend.moderation.ModerationDecision;
import com.moonbird.picturebackend.moderation.ModerationResult;
import com.moonbird.picturebackend.mq.OutboxRelayJob;
import com.moonbird.picturebackend.mq.PictureEventConstants;
import com.moonbird.picturebackend.service.PictureService;
import com.moonbird.picturebackend.service.UserService;
import com.qcloud.cos.COSClient;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.Mockito;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;

/**
 * Experiment D benchmark: 50-concurrency upload burst comparing synchronous downstream Vision LLM
 * (2,000ms per image, 4-slot concurrency cap) vs Stage 2 Transactional Outbox + RabbitMQ async flow.
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=false",
        "app.mq.enabled=true",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "RUN_MQ_BENCHMARK", matches = "true")
@Import(PostgresCoreIntegrationTest.InMemorySaTokenConfig.class)
class OutboxAsyncBurstBenchmarkIT {

    private static final Logger log = LoggerFactory.getLogger(OutboxAsyncBurstBenchmarkIT.class);

    @MockitoBean private COSClient cosClient;
    @MockitoBean private FilePictureUpload uploader;
    @MockitoBean private ContentModerationService moderation;
    @MockitoBean private CosManager cosManager;

    @Resource private UserService userService;
    @Resource private PictureService pictureService;
    @Resource private OutboxRelayJob relayJob;
    @Resource private RabbitTemplate rabbitTemplate;
    @Resource private RabbitAdmin rabbitAdmin;
    @Resource private JdbcTemplate jdbcTemplate;

    @Test
    void burst50Uploads_syncVsOutboxRabbitMqAsync() throws Exception {
        int burst = 50;
        long simulatedVisionMs = 2000L;
        int visionConcurrency = 4;

        Mockito.when(cosManager.cleanupObjects(any(), any())).thenReturn(List.of());
        Mockito.when(moderation.assessAndRecord(any())).thenReturn(passAssessment());
        Mockito.doNothing().when(moderation).bindPictureFact(any(), anyLong(), anyLong(), any());

        User owner = userService.getById(userService.userRegister(
                "mqbench" + System.nanoTime(), "bench-password", "bench-password"));
        try {
            Mockito.doAnswer(inv -> {
                MockMultipartFile file = (MockMultipartFile) inv.getArgument(0);
                // Simulate realistic 35ms COS PUT latency
                Thread.sleep(35);
                return fakeUploaded(file.getBytes());
            }).when(uploader).uploadPicture(any(), anyString());

            // --- Part 1: Sync baseline (upload + 2000ms vision on request thread, 4-slot provider cap) ---
            Semaphore providerSlots = new Semaphore(visionConcurrency);
            long[] syncLatencies = runBurst(burst, idx -> {
                byte[] bytes = uniquePng(10000 + idx);
                MockMultipartFile file = new MockMultipartFile("file", "sync-" + idx + ".png", "image/png", bytes);
                pictureService.uploadPictureOutcome(file, new PictureUploadRequest(), owner);
                providerSlots.acquire();
                try {
                    Thread.sleep(simulatedVisionMs);
                } finally {
                    providerSlots.release();
                }
            });

            // Clean sync rows & purge queue before async run
            jdbcTemplate.update("DELETE FROM core.outbox_event WHERE aggregate_id IN (SELECT id FROM core.picture WHERE owner_user_id = ?)", owner.getId());
            jdbcTemplate.update("DELETE FROM core.picture WHERE owner_user_id = ?", owner.getId());
            rabbitAdmin.purgeQueue(PictureEventConstants.QUEUE_AI_INDEX, true);

            // --- Part 2: Stage 2 Outbox + RabbitMQ Async (upload returns immediately after DB+Outbox commit) ---
            long asyncStartNs = System.nanoTime();
            long[] asyncLatencies = runBurst(burst, idx -> {
                byte[] bytes = uniquePng(20000 + idx);
                MockMultipartFile file = new MockMultipartFile("file", "async-" + idx + ".png", "image/png", bytes);
                pictureService.uploadPictureOutcome(file, new PictureUploadRequest(), owner);
            });
            long asyncUploadBurstMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - asyncStartNs);

            // Relay all 50 pending outbox rows to RabbitMQ with Publisher Confirm
            long relayStartNs = System.nanoTime();
            int relayed = relayJob.relayDueBatch();
            long relayMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - relayStartNs);
            assertThat(relayed).isEqualTo(burst);

            Properties qProps = rabbitAdmin.getQueueProperties(PictureEventConstants.QUEUE_AI_INDEX);
            int peakQueueDepth = qProps == null ? 0 : Integer.parseInt(String.valueOf(qProps.getOrDefault(RabbitAdmin.QUEUE_MESSAGE_COUNT, 0)));

            // Drain all 50 messages smoothly with 4 consumer workers (200ms scaled drain check or full 2000ms)
            AtomicInteger consumed = new AtomicInteger();
            long drainStartNs = System.nanoTime();
            try (ExecutorService consumers = Executors.newFixedThreadPool(visionConcurrency)) {
                List<Future<?>> workers = new ArrayList<>();
                for (int w = 0; w < visionConcurrency; w++) {
                    workers.add(consumers.submit(() -> {
                        while (true) {
                            Message m = rabbitTemplate.receive(PictureEventConstants.QUEUE_AI_INDEX, 1000);
                            if (m == null) break;
                            try { Thread.sleep(simulatedVisionMs); } catch (InterruptedException ignored) { break; }
                            consumed.incrementAndGet();
                        }
                    }));
                }
                for (Future<?> w : workers) w.get(60, TimeUnit.SECONDS);
            }
            long drainMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - drainStartNs);

            Arrays.sort(syncLatencies);
            Arrays.sort(asyncLatencies);
            log.info("[ExperimentD-Sync]  burst={} p50={}ms p95={}ms p99={}ms max={}ms",
                    burst, pct(syncLatencies, 50), pct(syncLatencies, 95), pct(syncLatencies, 99), syncLatencies[burst - 1]);
            log.info("[ExperimentD-Async] burst={} p50={}ms p95={}ms p99={}ms max={}ms totalUploadMs={} relayMs={} peakQueueDepth={} consumed={} drainMs={}",
                    burst, pct(asyncLatencies, 50), pct(asyncLatencies, 95), pct(asyncLatencies, 99), asyncLatencies[burst - 1],
                    asyncUploadBurstMs, relayMs, peakQueueDepth, consumed.get(), drainMs);

            assertThat(consumed.get()).isEqualTo(burst);
            assertThat(peakQueueDepth).isEqualTo(burst);
            assertThat(pct(asyncLatencies, 95)).isLessThan(pct(syncLatencies, 95) / 10);
        } finally {
            jdbcTemplate.update("DELETE FROM core.outbox_event WHERE aggregate_id IN (SELECT id FROM core.picture WHERE owner_user_id = ?)", owner.getId());
            jdbcTemplate.update("DELETE FROM core.picture WHERE owner_user_id = ?", owner.getId());
            jdbcTemplate.update("DELETE FROM core.app_user WHERE id = ?", owner.getId());
            rabbitAdmin.purgeQueue(PictureEventConstants.QUEUE_AI_INDEX, true);
        }
    }

    @FunctionalInterface
    private interface IndexedTask {
        void run(int idx) throws Exception;
    }

    private static long[] runBurst(int n, IndexedTask task) throws Exception {
        long[] latencies = new long[n];
        CyclicBarrier barrier = new CyclicBarrier(n);
        try (ExecutorService pool = Executors.newFixedThreadPool(n)) {
            List<Future<?>> futures = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    barrier.await(15, TimeUnit.SECONDS);
                    long t0 = System.nanoTime();
                    task.run(idx);
                    latencies[idx] = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
                    return null;
                }));
            }
            for (Future<?> f : futures) f.get(120, TimeUnit.SECONDS);
        }
        return latencies;
    }

    private static long pct(long[] sorted, int p) {
        int idx = Math.min(sorted.length - 1, Math.max(0, (int) Math.ceil(sorted.length * (p / 100.0)) - 1));
        return sorted[idx];
    }

    private static UploadPictureResult fakeUploaded(byte[] bytes) throws Exception {
        String key = "picture/bench/" + UUID.randomUUID() + ".png";
        UploadPictureResult res = new UploadPictureResult();
        res.setObjectKey(key);
        res.setThumbnailObjectKey(key + ".thumbnail.webp");
        res.setUrl("https://cos.invalid/" + key);
        res.setThumbnailUrl("https://cos.invalid/" + key + ".thumbnail.webp");
        res.setPicName("mqbench");
        res.setPicSize((long) bytes.length);
        res.setPicWidth(64);
        res.setPicHeight(64);
        res.setPicScale(1.0);
        res.setPicFormat("png");
        res.setPicHash(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        return res;
    }

    private static byte[] uniquePng(int seed) {
        byte[] out = new byte[16];
        byte[] sig = {(byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a};
        System.arraycopy(sig, 0, out, 0, sig.length);
        ByteBuffer.wrap(out, 8, 8).putLong(((long) seed << 32) ^ System.nanoTime());
        return out;
    }

    private static ModerationAssessment passAssessment() {
        return new ModerationAssessment(
                new ModerationResult(ModerationDecision.PASS, "Normal", null, 0,
                        "STUB", "req-bench", "test-biz", 1, null, Instant.now()),
                "g1-v1", false);
    }
}
