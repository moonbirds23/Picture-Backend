package com.moonbird.picturebackend;

import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.mapper.PictureMapper;
import com.moonbird.picturebackend.model.entity.Picture;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.service.PictureLifecycleService;
import com.moonbird.picturebackend.service.UserService;
import com.qcloud.cos.COSClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import jakarta.annotation.Resource;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Concurrent idempotency test. Runs without a wrapping test transaction so the
 * two threads observe committed data and each service call opens its own
 * transaction; created rows are removed afterwards.
 */
@SpringBootTest(properties = "spring.flyway.enabled=true")
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "RUN_EXTERNAL_INTEGRATION_TESTS", matches = "true")
@Import(PostgresCoreIntegrationTest.InMemorySaTokenConfig.class)
class PictureLifecycleConcurrencyIntegrationTest {

    @MockitoBean
    private COSClient cosClient;

    @Resource
    private UserService userService;

    @Resource
    private PictureMapper pictureMapper;

    @Resource
    private PictureLifecycleService pictureLifecycleService;

    @Resource
    private JdbcTemplate jdbcTemplate;

    @Test
    void concurrentIdenticalReviewUsesOneIdempotencySlotAndOneHistoryRow() throws Exception {
        String account = "c3conc" + System.nanoTime();
        Long adminId = userService.userRegister(account, "c3-conc-password", "c3-conc-password");
        User admin = userService.getById(adminId);
        admin.setUserRole("admin");
        userService.updateById(admin);

        Long ownerId = userService.userRegister(account + "o", "c3-conc-password", "c3-conc-password");
        Picture picture = new Picture();
        picture.setUrl("https://example.invalid/conc.png");
        picture.setName("p-conc");
        picture.setUserId(ownerId);
        picture.setOwnerUserId(ownerId);
        picture.setObjectKey("picture/conc.png");
        picture.setPicHash("d".repeat(64));
        picture.setSourceType("UPLOAD");
        picture.setStorageLocation("MAIN");
        picture.setVisibility("PUBLIC");
        picture.setReviewState("PENDING");
        picture.setReviewStatus(0);
        pictureMapper.insert(picture);
        Long pictureId = picture.getId();

        String idempotencyKey = "conc-key-" + System.nanoTime();
        int threads = 2;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        List<Future<Long>> futures;
        try {
            futures = java.util.stream.IntStream.range(0, threads)
                    .mapToObj(i -> executor.submit(() -> {
                        ready.countDown();
                        start.await();
                        try {
                            return pictureLifecycleService.review(pictureId, "APPROVED", "ok", admin, idempotencyKey).getId();
                        } catch (BusinessException e) {
                            // Only an in-flight/conflict outcome is acceptable for the loser.
                            if (e.getCode() != ErrorCode.CONFLICT_ERROR.getCode()) {
                                failure.compareAndSet(null, e);
                            }
                            return null;
                        }
                    }))
                    .toList();
            ready.await();
            start.countDown();
            for (Future<Long> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }

        assertThat(failure.get()).isNull();
        Picture persisted = pictureMapper.selectById(pictureId);
        assertThat(persisted.getReviewState()).isEqualTo("APPROVED");
        assertThat(reviewHistoryCount(pictureId)).isEqualTo(1);

        // Cleanup committed rows (order respects foreign keys).
        jdbcTemplate.update("DELETE FROM core.picture_review WHERE picture_id = ?", pictureId);
        jdbcTemplate.update("DELETE FROM core.internal_idempotency WHERE idempotency_key = ?", idempotencyKey);
        jdbcTemplate.update("DELETE FROM core.picture WHERE id = ?", pictureId);
        jdbcTemplate.update("DELETE FROM core.app_user WHERE id IN (?, ?)", adminId, ownerId);
    }

    private int reviewHistoryCount(Long pictureId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM core.picture_review WHERE picture_id = ?", Integer.class, pictureId);
        return count == null ? 0 : count;
    }
}
