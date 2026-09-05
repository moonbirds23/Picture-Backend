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

    @MockitoBean private com.moonbird.picturebackend.manager.upload.FilePictureUpload uploader;
    @Resource private com.moonbird.picturebackend.service.PictureService pictures;
    @Resource private com.moonbird.picturebackend.service.SpaceService spaces;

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
        byte[] bytes={6,7,8};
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
        byte[] bytes={9,10,11};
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
    void sameGeneratedKeyConcurrentlyCreatesOnlyOnce() throws Exception {
        User owner=userService.getById(userService.userRegister("keyrace"+System.nanoTime(),"race-password","race-password"));
        byte[] bytes={12,13,14};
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
            assertThat(tasks.get(0).get(25,TimeUnit.SECONDS)).isEqualTo(tasks.get(1).get(25,TimeUnit.SECONDS));
            org.mockito.Mockito.verify(uploader,org.mockito.Mockito.times(1)).uploadPicture(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString());
        }
    }

    @Test
    void crossSpaceDedupeReturnsExistingLocationWithoutMovingIt() throws Exception {
        User owner=userService.getById(userService.userRegister("spacededupe"+System.nanoTime(),"race-password","race-password"));
        byte[] bytes={15,16,17};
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

    private int reviewHistoryCount(Long pictureId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM core.picture_review WHERE picture_id = ?", Integer.class, pictureId);
        return count == null ? 0 : count;
    }
}
