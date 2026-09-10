package com.moonbird.picturebackend;

import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.manager.CosManager;
import com.moonbird.picturebackend.mapper.PictureMapper;
import com.moonbird.picturebackend.moderation.ContentModerationService;
import com.moonbird.picturebackend.moderation.ModerationAssessment;
import com.moonbird.picturebackend.moderation.ModerationDecision;
import com.moonbird.picturebackend.moderation.ModerationRequest;
import com.moonbird.picturebackend.moderation.ModerationResult;
import com.moonbird.picturebackend.model.entity.Picture;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.service.PictureLifecycleService;
import com.moonbird.picturebackend.service.UserService;
import com.qcloud.cos.COSClient;
import com.qcloud.cos.model.COSObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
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
import java.time.Instant;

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

    @MockitoBean private com.moonbird.picturebackend.manager.upload.FilePictureUpload uploader;
    @MockitoBean private ContentModerationService moderation;
    @MockitoBean private CosManager cosManager;
    @Resource private com.moonbird.picturebackend.service.PictureService pictures;
    @Resource private com.moonbird.picturebackend.service.SpaceService spaces;

    private final AtomicReference<ModerationDecision> nextDecision =
            new AtomicReference<>(ModerationDecision.PASS);

    @BeforeEach
    void allowModerationByDefault() {
        org.mockito.Mockito.when(moderation.assessAndRecord(org.mockito.ArgumentMatchers.any()))
                .thenAnswer(call -> {
                    ModerationRequest request = call.getArgument(0);
                    ModerationAssessment value = assessment(nextDecision.get());
                    if (request.pictureId() != null) {
                        jdbcTemplate.update("""
                                UPDATE core.picture SET moderation_state=?, moderated_resource_version=?,
                                    moderation_policy_version=?, moderated_at=now() WHERE id=?
                                """, value.result().decision().name(), request.resourceVersion(),
                                value.policyVersion(), request.pictureId());
                    }
                    return value;
                });
        org.mockito.Mockito.doAnswer(call -> {
            long pictureId = call.getArgument(1);
            long resourceVersion = call.getArgument(2);
            ModerationAssessment value = call.getArgument(3);
            jdbcTemplate.update("""
                    UPDATE core.picture SET moderation_state=?, moderated_resource_version=?,
                        moderation_policy_version=?, moderated_at=now() WHERE id=?
                    """, value.result().decision().name(), resourceVersion,
                    value.policyVersion(), pictureId);
            return null;
        }).when(moderation).bindPictureFact(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.any());
    }

    private com.moonbird.picturebackend.model.dto.file.UploadPictureResult uploaded(byte[] bytes) throws Exception {
        var value=new com.moonbird.picturebackend.model.dto.file.UploadPictureResult();
        String key="picture/race-"+java.util.UUID.randomUUID()+".png";
        value.setObjectKey(key);value.setUrl("https://cos.invalid/"+key);
        value.setPicName("race");value.setPicSize((long)bytes.length);value.setPicWidth(1);value.setPicHeight(1);
        value.setPicScale(1D);value.setPicFormat("png");
        value.setPicHash(java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)));
        return value;
    }

    @Test
    void secondDedupeHitPreservesOrdinaryUploadState() throws Exception {
        User owner=userService.getById(userService.userRegister("race"+System.nanoTime(),"race-password","race-password"));
        byte[] bytes=pngBytes(6,7,8);
        var file=new org.springframework.mock.web.MockMultipartFile("file","generated.png","image/png",bytes);
        var entered=new CountDownLatch(1);var committed=new CountDownLatch(1);
        org.mockito.Mockito.when(uploader.uploadPicture(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(call -> {
                    var input=(org.springframework.web.multipart.MultipartFile)call.getArgument(0);
                    if ("generated.png".equals(input.getOriginalFilename())) {
                        entered.countDown();
                        assertThat(committed.await(15,TimeUnit.SECONDS)).isTrue();
                    }
                    return uploaded(bytes);
                });
        try(var executor=Executors.newSingleThreadExecutor()) {
            var generated=executor.submit(()->pictureLifecycleService.createGenerated(file,"race",null,owner,"race-"+System.nanoTime()));
            assertThat(entered.await(15,TimeUnit.SECONDS)).isTrue();
            var ordinary=new org.springframework.mock.web.MockMultipartFile("file","ordinary.png","image/png",bytes);
            var p=pictures.getById(pictures.uploadPicture(ordinary,new com.moonbird.picturebackend.model.dto.picture.PictureUploadRequest(),owner).getId());
            jdbcTemplate.update("UPDATE core.picture SET visibility='PUBLIC',review_status='APPROVED' WHERE id=?",p.getId());
            committed.countDown();
            var result=generated.get(20,TimeUnit.SECONDS);
            assertThat(result.getId()).isEqualTo(p.getId());
            assertThat(result.getSourceType()).isEqualTo("UPLOAD");
            assertThat(result.getVisibility()).isEqualTo("PUBLIC");
            assertThat(result.getReviewState()).isEqualTo("APPROVED");
            jdbcTemplate.update("DELETE FROM core.internal_idempotency WHERE resource_id=?",p.getId());
            jdbcTemplate.update("DELETE FROM core.picture WHERE id=?",p.getId());
        } finally { committed.countDown(); }
    }

    @Test
    void differentKeysSameHashConcurrentlyReturnOnePicture() throws Exception {
        User owner=userService.getById(userService.userRegister("hashrace"+System.nanoTime(),"race-password","race-password"));
        byte[] bytes=pngBytes(9,10,11);
        var barrier=new java.util.concurrent.CyclicBarrier(2);
        org.mockito.Mockito.when(uploader.uploadPicture(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(call -> {barrier.await(15,TimeUnit.SECONDS);return uploaded(bytes);});
        try(var executor=Executors.newFixedThreadPool(2)) {
            var tasks=java.util.stream.IntStream.range(0,2).mapToObj(i -> executor.submit(()->
                pictureLifecycleService.createGenerated(new org.springframework.mock.web.MockMultipartFile("file","race.png","image/png",bytes),
                        "race",null,owner,"hash-race-"+owner.getId()+"-"+i).getId())).toList();
            Long first=tasks.get(0).get(25,TimeUnit.SECONDS);
            assertThat(tasks.get(1).get(25,TimeUnit.SECONDS)).isEqualTo(first);
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM core.picture WHERE owner_user_id=?",Long.class,owner.getId())).isEqualTo(1L);
        }
    }

    @Test
    void differentExternalAssetsWithSameBytesConcurrentlyReturnOneOwnedPicture() throws Exception {
        User owner=userService.getById(userService.userRegister(
                "importrace"+System.nanoTime(),"race-password","race-password"));
        byte[] bytes=pngBytes(31,32,33);
        var barrier=new java.util.concurrent.CyclicBarrier(2);
        org.mockito.Mockito.when(uploader.uploadPicture(
                        org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(call -> {barrier.await(15,TimeUnit.SECONDS);return uploaded(bytes);});
        try(var executor=Executors.newFixedThreadPool(2)) {
            var tasks=java.util.stream.IntStream.range(0,2).mapToObj(i -> executor.submit(() ->
                    pictureLifecycleService.createImported(
                            new org.springframework.mock.web.MockMultipartFile(
                                    "file","asset.png","image/png",bytes),
                            "PEXELS",String.valueOf(1000+i),"asset",null,owner,
                            "import-race-"+owner.getId()+"-"+i).getId())).toList();
            Long first=tasks.get(0).get(25,TimeUnit.SECONDS);
            assertThat(tasks.get(1).get(25,TimeUnit.SECONDS)).isEqualTo(first);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM core.picture WHERE owner_user_id=?",Long.class,owner.getId()))
                    .isEqualTo(1L);
        }
    }

    @Test
    void sameGeneratedKeyConcurrentlyCreatesOnlyOnce() throws Exception {
        User owner=userService.getById(userService.userRegister("keyrace"+System.nanoTime(),"race-password","race-password"));
        byte[] bytes=pngBytes(12,13,14);
        org.mockito.Mockito.when(uploader.uploadPicture(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(call -> uploaded(bytes));
        var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var tasks=java.util.stream.IntStream.range(0,2).mapToObj(i -> pool.submit(()-> {
                start.await();
                return pictureLifecycleService.createGenerated(new org.springframework.mock.web.MockMultipartFile("file","race.png","image/png",bytes),
                        "same",null,owner,"same-key-"+owner.getId()).getId();
            })).toList();
            start.countDown();
            java.util.List<Long> completed = new java.util.ArrayList<>();
            for (Future<Long> task : tasks) {
                try {
                    completed.add(task.get(25,TimeUnit.SECONDS));
                } catch (java.util.concurrent.ExecutionException failure) {
                    assertThat(failure.getCause()).isInstanceOfSatisfying(BusinessException.class,
                            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.CONFLICT_ERROR.getCode()));
                }
            }
            assertThat(completed).hasSize(1);
            Long replayed = pictureLifecycleService.createGenerated(
                    new org.springframework.mock.web.MockMultipartFile("file","race.png","image/png",bytes),
                    "same",null,owner,"same-key-"+owner.getId()).getId();
            assertThat(replayed).isEqualTo(completed.getFirst());
            org.mockito.Mockito.verify(uploader,org.mockito.Mockito.times(1)).uploadPicture(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString());
        }
    }

    @Test
    void crossSpaceDedupeReturnsExistingLocationWithoutMovingIt() throws Exception {
        User owner=userService.getById(userService.userRegister("spacededupe"+System.nanoTime(),"race-password","race-password"));
        byte[] bytes=pngBytes(15,16,17);
        org.mockito.Mockito.when(uploader.uploadPicture(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(call -> uploaded(bytes));
        var file=new org.springframework.mock.web.MockMultipartFile("file","race.png","image/png",bytes);
        Long existing=pictures.uploadPicture(file,new com.moonbird.picturebackend.model.dto.picture.PictureUploadRequest(),owner).getId();
        var input=new com.moonbird.picturebackend.model.dto.space.SpaceAddRequest();input.setSpaceName("dedupe");input.setSpaceType(1);
        Long requestedSpace=spaces.addSpace(input,owner);
        var result=pictureLifecycleService.createGenerated(file,"same",requestedSpace,owner,"space-key-"+owner.getId());
        assertThat(result.getId()).isEqualTo(existing);
        assertThat(result.getSpaceId()).isNull();
        assertThat(result.getSourceType()).isEqualTo("UPLOAD");
        assertThat(jdbcTemplate.queryForObject("SELECT total_picture_count FROM core.space WHERE id=?",Long.class,requestedSpace)).isZero();
    }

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

    @Test
    void uploadPassReviewErrorPersistPrivatelyAndBlockNeverReachesStorage() throws Exception {
        User owner = userService.getById(userService.userRegister(
                "g1upload" + System.nanoTime(), "g1-upload-password", "g1-upload-password"));
        try {
            for (ModerationDecision decision : List.of(ModerationDecision.PASS,
                    ModerationDecision.REVIEW, ModerationDecision.ERROR)) {
                nextDecision.set(decision);
                byte[] bytes = pngBytes(decision.ordinal(), 77);
                org.mockito.Mockito.when(uploader.uploadPicture(org.mockito.ArgumentMatchers.any(),
                                org.mockito.ArgumentMatchers.anyString()))
                        .thenReturn(uploaded(bytes));
                Long pictureId = pictures.uploadPicture(
                        new org.springframework.mock.web.MockMultipartFile("file", decision + ".png",
                                "image/png", bytes),
                        new com.moonbird.picturebackend.model.dto.picture.PictureUploadRequest(), owner).getId();
                Picture persisted = pictures.getById(pictureId);
                assertThat(persisted.getVisibility()).isEqualTo("PRIVATE");
                assertThat(persisted.getModerationState()).isEqualTo(decision.name());
            }

            long storedBeforeBlock = org.mockito.Mockito.mockingDetails(uploader).getInvocations().size();
            nextDecision.set(ModerationDecision.BLOCK);
            assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> pictures.uploadPicture(
                    new org.springframework.mock.web.MockMultipartFile("file", "blocked.png", "image/png",
                            pngBytes(99)),
                    new com.moonbird.picturebackend.model.dto.picture.PictureUploadRequest(), owner)))
                    .isInstanceOfSatisfying(BusinessException.class,
                            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.CONTENT_BLOCKED.getCode()));
            assertThat(org.mockito.Mockito.mockingDetails(uploader).getInvocations()).hasSize((int) storedBeforeBlock);
        } finally {
            jdbcTemplate.update("DELETE FROM core.picture WHERE owner_user_id=?", owner.getId());
            jdbcTemplate.update("DELETE FROM core.app_user WHERE id=?", owner.getId());
        }
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void generatedNonPassAndImportedBlockLeaveNoVisiblePictureWhileImportedReviewIsQuarantined() throws Exception {
        User owner = userService.getById(userService.userRegister(
                "g1lifecycle" + System.nanoTime(), "g1-lifecycle-password", "g1-lifecycle-password"));
        try {
            for (ModerationDecision decision : List.of(ModerationDecision.REVIEW,
                    ModerationDecision.BLOCK, ModerationDecision.ERROR)) {
                nextDecision.set(decision);
                assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> pictureLifecycleService.createGenerated(
                        new org.springframework.mock.web.MockMultipartFile("file", decision + ".png", "image/png",
                                pngBytes(decision.ordinal(), 33)), "generated", null, owner,
                        "generated-" + decision + "-" + owner.getId())))
                        .isInstanceOf(BusinessException.class);
            }
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM core.picture WHERE owner_user_id=?", Long.class, owner.getId())).isZero();

            nextDecision.set(ModerationDecision.REVIEW);
            byte[] reviewBytes = pngBytes(44);
            org.mockito.Mockito.when(uploader.uploadPicture(org.mockito.ArgumentMatchers.any(),
                            org.mockito.ArgumentMatchers.anyString())).thenReturn(uploaded(reviewBytes));
            Picture imported = pictureLifecycleService.createImported(
                    new org.springframework.mock.web.MockMultipartFile("file", "review.png", "image/png", reviewBytes),
                    "PEXELS", "10001", "review", null, owner,
                    "import-review-" + owner.getId());
            assertThat(imported.getVisibility()).isEqualTo("PRIVATE");
            assertThat(imported.getModerationState()).isEqualTo("REVIEW");

            nextDecision.set(ModerationDecision.BLOCK);
            assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> pictureLifecycleService.createImported(
                    new org.springframework.mock.web.MockMultipartFile("file", "block.png", "image/png", pngBytes(45)),
                    "PEXELS", "10002", "block", null, owner,
                    "import-block-" + owner.getId()))).isInstanceOf(BusinessException.class);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM core.picture WHERE owner_user_id=?", Long.class, owner.getId())).isEqualTo(1L);
        } finally { /* Spring test transaction rolls back immutable provenance and picture rows. */ }
    }

    @Test
    void databaseFailureAfterObjectSaveCompensatesBothObjectKeys() throws Exception {
        nextDecision.set(ModerationDecision.PASS);
        byte[] bytes = pngBytes(55);
        var upload = uploaded(bytes);
        upload.setThumbnailObjectKey(upload.getObjectKey() + ".thumbnail.webp");
        org.mockito.Mockito.when(uploader.uploadPicture(org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.anyString())).thenReturn(upload);
        org.mockito.Mockito.when(cosManager.cleanupObjects(org.mockito.ArgumentMatchers.any()))
                .thenReturn(List.of());
        User nonexistent = new User();
        nonexistent.setId(Long.MAX_VALUE - 7);
        nonexistent.setRole("USER");

        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> pictures.uploadPicture(
                new org.springframework.mock.web.MockMultipartFile("file", "db-failure.png", "image/png", bytes),
                new com.moonbird.picturebackend.model.dto.picture.PictureUploadRequest(), nonexistent)))
                .isNotNull();
        org.mockito.Mockito.verify(cosManager).cleanupObjects(upload.getObjectKey(), upload.getThumbnailObjectKey());
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void publicationRechecksChangedResourceAndFailsClosedBeforeHumanQueue() throws Exception {
        User owner = userService.getById(userService.userRegister(
                "g1publish" + System.nanoTime(), "g1-publish-password", "g1-publish-password"));
        byte[] bytes = pngBytes(71);
        org.mockito.Mockito.when(uploader.uploadPicture(org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.anyString())).thenReturn(uploaded(bytes));
        nextDecision.set(ModerationDecision.PASS);
        Long pictureId = pictures.uploadPicture(
                new org.springframework.mock.web.MockMultipartFile("file", "publish.png", "image/png", bytes),
                new com.moonbird.picturebackend.model.dto.picture.PictureUploadRequest(), owner).getId();

        Picture changed = pictures.getById(pictureId);
        changed.setName("content-affecting-change");
        assertThat(pictures.updateById(changed)).isTrue();
        Picture invalidated = pictures.getById(pictureId);
        assertThat(invalidated.getModerationState()).isEqualTo("NOT_CHECKED");

        org.mockito.Mockito.when(cosManager.getObject(org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(call -> {
                    COSObject object = org.mockito.Mockito.mock(COSObject.class);
                    com.qcloud.cos.model.COSObjectInputStream stream =
                            org.mockito.Mockito.mock(com.qcloud.cos.model.COSObjectInputStream.class);
                    org.mockito.Mockito.when(stream.readAllBytes()).thenReturn(bytes);
                    org.mockito.Mockito.when(object.getObjectContent()).thenReturn(stream);
                    return object;
                });
        nextDecision.set(ModerationDecision.ERROR);
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() ->
                pictureLifecycleService.publish(pictureId, owner)))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getCode()).isEqualTo(
                                ErrorCode.SAFETY_SERVICE_UNAVAILABLE.getCode()));
        assertThat(pictures.getById(pictureId).getVisibility()).isEqualTo("PRIVATE");
        org.mockito.ArgumentCaptor<ModerationRequest> request =
                org.mockito.ArgumentCaptor.forClass(ModerationRequest.class);
        org.mockito.Mockito.verify(moderation, org.mockito.Mockito.atLeastOnce())
                .assessAndRecord(request.capture());
        assertThat(request.getAllValues()).anySatisfy(value -> {
            assertThat(value.scene()).isEqualTo(
                    com.moonbird.picturebackend.moderation.ModerationScene.PUBLICATION);
            assertThat(value.pictureId()).isEqualTo(pictureId);
            assertThat(value.resourceVersion()).isEqualTo(invalidated.getResourceVersion());
        });
    }

    private int reviewHistoryCount(Long pictureId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM core.picture_review WHERE picture_id = ?", Integer.class, pictureId);
        return count == null ? 0 : count;
    }

    private static ModerationAssessment assessment(ModerationDecision decision) {
        var error = decision == ModerationDecision.ERROR
                ? com.moonbird.picturebackend.moderation.ModerationErrorCategory.UPSTREAM_SERVER : null;
        return new ModerationAssessment(new ModerationResult(decision, "Test", null, 0,
                "STUB", "request-id", "test-biz", 1, error, Instant.now()), "g1-test", false);
    }

    private static byte[] pngBytes(int... tail) {
        byte[] bytes = new byte[8 + tail.length];
        byte[] signature = {(byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a};
        System.arraycopy(signature, 0, bytes, 0, signature.length);
        for (int i = 0; i < tail.length; i++) bytes[8 + i] = (byte) tail[i];
        return bytes;
    }
}
