package com.moonbird.picturebackend;

import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.manager.CosManager;
import com.moonbird.picturebackend.manager.upload.FilePictureUpload;
import com.moonbird.picturebackend.model.dto.file.UploadPictureResult;
import com.moonbird.picturebackend.model.dto.picture.PictureUploadRequest;
import com.moonbird.picturebackend.model.dto.space.SpaceAddRequest;
import com.moonbird.picturebackend.model.entity.Picture;
import com.moonbird.picturebackend.model.entity.Space;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.moderation.ContentModerationService;
import com.moonbird.picturebackend.moderation.ModerationAssessment;
import com.moonbird.picturebackend.moderation.ModerationDecision;
import com.moonbird.picturebackend.moderation.ModerationRequest;
import com.moonbird.picturebackend.moderation.ModerationResult;
import com.moonbird.picturebackend.service.PictureLifecycleService;
import com.moonbird.picturebackend.service.PictureService;
import com.moonbird.picturebackend.service.SpaceService;
import com.moonbird.picturebackend.service.UserService;
import com.moonbird.picturebackend.service.quota.DbAtomicQuotaGuard;
import com.moonbird.picturebackend.service.quota.RedisLuaQuotaGuard;
import com.moonbird.picturebackend.service.quota.SpaceQuotaProperties;
import com.qcloud.cos.COSClient;
import com.qcloud.cos.model.COSObject;
import com.qcloud.cos.model.COSObjectInputStream;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.Mockito;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * Stage 1 high-concurrency integration tests against live PostgreSQL 16 (and Redis 7 when configured).
 *
 * <p>Validates:
 * <ul>
 *   <li>50 concurrent uploads competing for a 5-picture space quota (DB CAS vs Redis Lua)</li>
 *   <li>20 concurrent 3MB uploads competing for a 10MB space quota</li>
 *   <li>20 concurrent deletes of the same picture releasing quota exactly once</li>
 *   <li>Short-transaction publish rejecting concurrent edits cleanly via resource_version CAS</li>
 *   <li>V10 PostgreSQL CHECK constraints rejecting direct oversell or negative counts</li>
 * </ul></p>
 */
@SpringBootTest(properties = "spring.flyway.enabled=true")
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "RUN_EXTERNAL_INTEGRATION_TESTS", matches = "true")
@Import(PostgresCoreIntegrationTest.InMemorySaTokenConfig.class)
class SpaceQuotaConcurrencyIT {

    private static final Logger log = LoggerFactory.getLogger(SpaceQuotaConcurrencyIT.class);

    @MockitoBean private COSClient cosClient;
    @MockitoBean private FilePictureUpload uploader;
    @MockitoBean private ContentModerationService moderation;
    @MockitoBean private CosManager cosManager;

    @Resource private UserService userService;
    @Resource private SpaceService spaceService;
    @Resource private PictureService pictureService;
    @Resource private PictureLifecycleService pictureLifecycleService;
    @Resource private JdbcTemplate jdbcTemplate;
    @Resource private SpaceQuotaProperties quotaProperties;
    @Resource private RedisLuaQuotaGuard redisLuaQuotaGuard;

    private final List<Long> createdUsers = new ArrayList<>();
    private final List<Long> createdSpaces = new ArrayList<>();

    @BeforeEach
    void setupDefaults() {
        quotaProperties.setStrategy(DbAtomicQuotaGuard.STRATEGY);
        Mockito.when(cosManager.cleanupObjects(any(), any())).thenReturn(List.of());
        Mockito.when(cosManager.normalizeKey(anyString())).thenAnswer(inv -> inv.getArgument(0));
        Mockito.when(moderation.assessAndRecord(any())).thenAnswer(call -> {
            ModerationRequest request = call.getArgument(0);
            ModerationAssessment value = passAssessment();
            if (request.pictureId() != null) {
                jdbcTemplate.update("""
                        UPDATE core.picture
                        SET moderation_state = 'PASS',
                            moderated_resource_version = ?,
                            moderation_policy_version = ?,
                            moderated_at = now()
                        WHERE id = ? AND resource_version = ?
                        """, request.resourceVersion(), value.policyVersion(),
                        request.pictureId(), request.resourceVersion());
            }
            return value;
        });
        Mockito.doAnswer(call -> {
            long pictureId = call.getArgument(1);
            long resourceVersion = call.getArgument(2);
            ModerationAssessment value = call.getArgument(3);
            jdbcTemplate.update("""
                    UPDATE core.picture
                    SET moderation_state = 'PASS',
                        moderated_resource_version = ?,
                        moderation_policy_version = ?,
                        moderated_at = now()
                    WHERE id = ?
                    """, resourceVersion, value.policyVersion(), pictureId);
            return null;
        }).when(moderation).bindPictureFact(any(), anyLong(), anyLong(), any());
    }

    @AfterEach
    void cleanupData() {
        quotaProperties.setStrategy(DbAtomicQuotaGuard.STRATEGY);
        for (Long spaceId : createdSpaces) {
            redisLuaQuotaGuard.evictSpaceKey(spaceId);
            jdbcTemplate.update("DELETE FROM core.object_cleanup_task WHERE object_key LIKE ?", "space/" + spaceId + "/%");
            jdbcTemplate.update("DELETE FROM core.picture WHERE space_id = ?", spaceId);
            jdbcTemplate.update("DELETE FROM core.space_user WHERE space_id = ?", spaceId);
            jdbcTemplate.update("DELETE FROM core.space WHERE id = ?", spaceId);
        }
        for (Long userId : createdUsers) {
            jdbcTemplate.update("DELETE FROM core.picture WHERE owner_user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM core.space_user WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM core.space WHERE owner_user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM core.app_user WHERE id = ?", userId);
        }
        createdSpaces.clear();
        createdUsers.clear();
    }

    @Test
    void concurrent50UploadsCountLimit_dbCas_zeroOversell_10Rounds() throws Exception {
        for (int round = 1; round <= 10; round++) {
            runCountQuotaRace(DbAtomicQuotaGuard.STRATEGY, 50, 5, false);
        }
    }

    @Test
    void concurrent50UploadsCountLimit_redisLua_blocksOvershootBeforeCos() throws Exception {
        runCountQuotaRace(RedisLuaQuotaGuard.STRATEGY, 50, 5, true);
    }

    @Test
    void concurrent20UploadsSizeLimit_exactByteBoundary() throws Exception {
        long threeMb = 3L * 1024 * 1024;
        long tenMb = 10L * 1024 * 1024;
        User owner = createUser("szrace");
        Long spaceId = createTeamSpace(owner, 100L, tenMb);

        AtomicInteger cosUploads = new AtomicInteger();
        Mockito.when(uploader.uploadPicture(any(), anyString())).thenAnswer(inv -> {
            cosUploads.incrementAndGet();
            MockMultipartFile file = (MockMultipartFile) inv.getArgument(0);
            return fakeUploaded(spaceId, file.getBytes(), threeMb);
        });

        int threads = 20;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger quotaRejected = new AtomicInteger();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    byte[] bytes = uniquePng(2000 + idx);
                    MockMultipartFile file = new MockMultipartFile("file", "sz-" + idx + ".png", "image/png", bytes);
                    PictureUploadRequest req = new PictureUploadRequest();
                    req.setSpaceId(spaceId);
                    req.setPicName("sz-" + idx);
                    barrier.await(15, TimeUnit.SECONDS);
                    try {
                        pictureService.uploadPictureOutcome(file, req, owner);
                        succeeded.incrementAndGet();
                    } catch (BusinessException ex) {
                        assertThat(ex.getCode()).isEqualTo(ErrorCode.SPACE_QUOTA_EXCEEDED.getCode());
                        quotaRejected.incrementAndGet();
                    }
                    return null;
                }));
            }
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }

        Space space = spaceService.getById(spaceId);
        Long activeCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM core.picture WHERE space_id = ? AND deleted_at IS NULL",
                Long.class, spaceId);
        log.info("[Stage1-SizeRace] threads={} succeeded={} rejected={} totalSize={}MB activePictures={} cosCalls={}",
                threads, succeeded.get(), quotaRejected.get(), space.getTotalSizeBytes() / (1024 * 1024), activeCount, cosUploads.get());

        assertThat(succeeded.get()).isEqualTo(3);
        assertThat(quotaRejected.get()).isEqualTo(17);
        assertThat(space.getTotalPictureCount()).isEqualTo(3L);
        assertThat(space.getTotalSizeBytes()).isEqualTo(3L * threeMb);
        assertThat(space.getTotalSizeBytes()).isLessThanOrEqualTo(tenMb);
        assertThat(activeCount).isEqualTo(3L);
    }

    @Test
    void concurrent20DeletesSamePicture_releasesQuotaExactlyOnce() throws Exception {
        long threeMb = 3L * 1024 * 1024;
        User owner = createUser("delrace");
        Long spaceId = createTeamSpace(owner, 10L, 50L * 1024 * 1024);

        byte[] bytes = uniquePng(9001);
        Mockito.when(uploader.uploadPicture(any(), anyString()))
                .thenReturn(fakeUploaded(spaceId, bytes, threeMb));
        PictureUploadRequest req = new PictureUploadRequest();
        req.setSpaceId(spaceId);
        req.setPicName("to-delete");
        Long pictureId = pictureService.uploadPictureOutcome(
                new MockMultipartFile("file", "del.png", "image/png", bytes), req, owner).picture().getId();

        assertThat(spaceService.getById(spaceId).getTotalPictureCount()).isEqualTo(1L);
        assertThat(spaceService.getById(spaceId).getTotalSizeBytes()).isEqualTo(threeMb);

        int threads = 20;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    barrier.await(15, TimeUnit.SECONDS);
                    try {
                        pictureService.deletePicture(pictureId, owner);
                        succeeded.incrementAndGet();
                    } catch (BusinessException ex) {
                        failed.incrementAndGet();
                    }
                    return null;
                }));
            }
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }

        Space space = spaceService.getById(spaceId);
        log.info("[Stage1-DeleteRace] threads={} succeeded={} failed={} remainingCount={} remainingSize={}",
                threads, succeeded.get(), failed.get(), space.getTotalPictureCount(), space.getTotalSizeBytes());
        assertThat(succeeded.get()).isEqualTo(1);
        assertThat(failed.get()).isEqualTo(19);
        assertThat(space.getTotalPictureCount()).isZero();
        assertThat(space.getTotalSizeBytes()).isZero();
    }

    @Test
    void publishShortTxDetectsConcurrentEditVersionConflict() throws Exception {
        User owner = createUser("pubrace");
        byte[] bytes = uniquePng(7001);
        Mockito.when(uploader.uploadPicture(any(), anyString())).thenReturn(fakeUploaded(null, bytes, bytes.length));
        Long pictureId = pictureService.uploadPictureOutcome(
                new MockMultipartFile("file", "pub.png", "image/png", bytes),
                new PictureUploadRequest(), owner).picture().getId();

        // While COS download runs outside DB tx, simulate a concurrent edit bumping resource_version.
        Mockito.when(cosManager.getObject(anyString())).thenAnswer(inv -> {
            jdbcTemplate.update("UPDATE core.picture SET name = 'edited-during-cos' WHERE id = ?", pictureId);
            COSObject obj = Mockito.mock(COSObject.class);
            COSObjectInputStream stream = Mockito.mock(COSObjectInputStream.class);
            Mockito.when(stream.readAllBytes()).thenReturn(bytes);
            Mockito.when(obj.getObjectContent()).thenReturn(stream);
            return obj;
        });

        assertThatThrownBy(() -> pictureLifecycleService.publish(pictureId, owner))
                .isInstanceOfSatisfying(BusinessException.class,
                        err -> assertThat(err.getCode()).isEqualTo(ErrorCode.CONFLICT_ERROR.getCode()));

        Picture after = pictureService.getById(pictureId);
        assertThat(after.getVisibility()).isEqualTo("PRIVATE");
        assertThat(after.getReviewState()).isEqualTo("NOT_SUBMITTED");
    }

    @Test
    void v10DbCheckConstraintRejectsDirectOversellAndNegative() {
        User owner = createUser("cktest");
        Long spaceId = createTeamSpace(owner, 5L, 1024L);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE core.space SET total_picture_count = 6 WHERE id = ?", spaceId))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE core.space SET total_size_bytes = -1 WHERE id = ?", spaceId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private void runCountQuotaRace(String strategy, int threads, int maxCount, boolean expectCosIntercepted) throws Exception {
        quotaProperties.setStrategy(strategy);
        User owner = createUser("cnt" + strategy.replace("-", ""));
        Long spaceId = createTeamSpace(owner, maxCount, 50L * 1024 * 1024);

        AtomicInteger cosUploadCalls = new AtomicInteger();
        AtomicInteger cosCleanupCalls = new AtomicInteger();
        Mockito.doAnswer(inv -> {
            cosUploadCalls.incrementAndGet();
            MockMultipartFile file = (MockMultipartFile) inv.getArgument(0);
            return fakeUploaded(spaceId, file.getBytes(), file.getSize());
        }).when(uploader).uploadPicture(any(), anyString());
        Mockito.doAnswer(inv -> {
            cosCleanupCalls.incrementAndGet();
            return List.of();
        }).when(cosManager).cleanupObjects(any(), any());

        long startedNs = System.nanoTime();
        CyclicBarrier barrier = new CyclicBarrier(threads);
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger quotaRejected = new AtomicInteger();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    byte[] bytes = uniquePng((strategy.hashCode() & 0xffff) * 100 + idx);
                    MockMultipartFile file = new MockMultipartFile("file", "p-" + idx + ".png", "image/png", bytes);
                    PictureUploadRequest req = new PictureUploadRequest();
                    req.setSpaceId(spaceId);
                    req.setPicName("p-" + idx);
                    barrier.await(15, TimeUnit.SECONDS);
                    try {
                        pictureService.uploadPictureOutcome(file, req, owner);
                        succeeded.incrementAndGet();
                    } catch (BusinessException ex) {
                        assertThat(ex.getCode()).isEqualTo(ErrorCode.SPACE_QUOTA_EXCEEDED.getCode());
                        quotaRejected.incrementAndGet();
                    }
                    return null;
                }));
            }
            for (Future<?> f : futures) {
                f.get(45, TimeUnit.SECONDS);
            }
        }
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNs);

        Space space = spaceService.getById(spaceId);
        Long activeCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM core.picture WHERE space_id = ? AND deleted_at IS NULL",
                Long.class, spaceId);

        log.info("[Stage1-CountRace] strategy={} threads={} limit={} succeeded={} rejected={} cosUploads={} cosCleanups={} spaceCount={} spaceVersion={} activePictures={} elapsedMs={}",
                strategy, threads, maxCount, succeeded.get(), quotaRejected.get(),
                cosUploadCalls.get(), cosCleanupCalls.get(),
                space.getTotalPictureCount(), space.getVersion(), activeCount, elapsedMs);

        assertThat(succeeded.get()).isEqualTo(maxCount);
        assertThat(quotaRejected.get()).isEqualTo(threads - maxCount);
        assertThat(space.getTotalPictureCount()).isEqualTo((long) maxCount);
        assertThat(space.getVersion()).isEqualTo((long) maxCount);
        assertThat(activeCount).isEqualTo((long) maxCount);
        assertThat(cosCleanupCalls.get()).isEqualTo(cosUploadCalls.get() - maxCount);
        if (expectCosIntercepted) {
            assertThat(cosUploadCalls.get()).isEqualTo(maxCount);
        }
    }

    private User createUser(String prefix) {
        String account = prefix + System.nanoTime();
        Long id = userService.userRegister(account, "stage1-password", "stage1-password");
        createdUsers.add(id);
        return userService.getById(id);
    }

    private Long createTeamSpace(User owner, long maxCount, long maxSizeBytes) {
        SpaceAddRequest req = new SpaceAddRequest();
        req.setSpaceName("s1-" + (System.nanoTime() % 1_000_000));
        req.setSpaceType(1);
        Long spaceId = spaceService.addSpace(req, owner);
        createdSpaces.add(spaceId);
        jdbcTemplate.update("UPDATE core.space SET max_picture_count = ?, max_size_bytes = ? WHERE id = ?",
                maxCount, maxSizeBytes, spaceId);
        return spaceId;
    }

    private static UploadPictureResult fakeUploaded(Long spaceId, byte[] bytes, long reportedSize) throws Exception {
        String prefix = spaceId == null ? "picture/test" : "space/" + spaceId;
        String key = prefix + "/" + UUID.randomUUID() + ".png";
        UploadPictureResult res = new UploadPictureResult();
        res.setObjectKey(key);
        res.setThumbnailObjectKey(key + ".thumbnail.webp");
        res.setUrl("https://cos.invalid/" + key);
        res.setThumbnailUrl("https://cos.invalid/" + key + ".thumbnail.webp");
        res.setPicName("stage1");
        res.setPicSize(reportedSize);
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
                        "STUB", "req-stage1", "test-biz", 1, null, Instant.now()),
                "g1-test", false);
    }
}
