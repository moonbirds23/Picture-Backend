package com.moonbird.picturebackend.service.quota;

import com.moonbird.picturebackend.config.CosClientConfig;
import com.moonbird.picturebackend.config.PictureUploadProperties;
import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.manager.CosManager;
import com.moonbird.picturebackend.manager.upload.FilePictureUpload;
import com.moonbird.picturebackend.manager.upload.PictureFileValidator;
import com.moonbird.picturebackend.service.ObjectCleanupService;
import com.qcloud.cos.COSClient;
import com.qcloud.cos.model.PutObjectRequest;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SpaceQuotaAndUploadSafetyTest {

    @Test
    void dbAtomicGuardFastFailsBeforeCosWhenCountOrSizeExceeded() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), eq(10L))).thenReturn(List.of(Map.of(
                "total_picture_count", 5L,
                "max_picture_count", 5L,
                "total_size_bytes", 1024L,
                "max_size_bytes", 10_000L)));
        DbAtomicQuotaGuard guard = new DbAtomicQuotaGuard(jdbc);

        assertThatThrownBy(() -> guard.preCheckAndReserve(10L, 1L, 100L))
                .isInstanceOfSatisfying(BusinessException.class,
                        err -> assertThat(err.getCode()).isEqualTo(ErrorCode.SPACE_QUOTA_EXCEEDED.getCode()));
    }

    @Test
    void dbAtomicGuardThrowsQuotaExceededWhenConditionalUpdateMatchesZeroRows() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(), any(), any(), any(), any())).thenReturn(0);
        DbAtomicQuotaGuard guard = new DbAtomicQuotaGuard(jdbc);
        QuotaReservation reservation = new QuotaReservation(10L, 1L, 500L, 500L, DbAtomicQuotaGuard.STRATEGY, false);

        assertThatThrownBy(() -> guard.commitInTransaction(reservation))
                .isInstanceOfSatisfying(BusinessException.class,
                        err -> assertThat(err.getCode()).isEqualTo(ErrorCode.SPACE_QUOTA_EXCEEDED.getCode()));
    }

    @Test
    void dbAtomicGuardClampsNegativeDeleteSizeToZero() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), eq(0L), eq(10L))).thenReturn(1);
        DbAtomicQuotaGuard guard = new DbAtomicQuotaGuard(jdbc);

        guard.releaseOnDeleteInTransaction(10L, -99L);

        verify(jdbc).update(contains("GREATEST(0"), eq(0L), eq(10L));
    }

    @Test
    void redisLuaGuardRejectsWhenScriptReturnsZeroAndDegradesOnRedisFailure() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), eq(10L))).thenReturn(List.of(Map.of(
                "total_picture_count", 4L,
                "max_picture_count", 5L,
                "total_size_bytes", 1000L,
                "max_size_bytes", 5000L)));
        DbAtomicQuotaGuard dbGuard = new DbAtomicQuotaGuard(jdbc);
        SpaceQuotaProperties props = new SpaceQuotaProperties();
        props.setStrategy(RedisLuaQuotaGuard.STRATEGY);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisLuaQuotaGuard luaGuard = new RedisLuaQuotaGuard(dbGuard, props, redis);

        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(0L);
        assertThatThrownBy(() -> luaGuard.preCheckAndReserve(10L, 1L, 500L))
                .isInstanceOfSatisfying(BusinessException.class,
                        err -> assertThat(err.getCode()).isEqualTo(ErrorCode.SPACE_QUOTA_EXCEEDED.getCode()));

        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenThrow(new RuntimeException("redis down"));
        QuotaReservation fallback = luaGuard.preCheckAndReserve(10L, 1L, 500L);
        assertThat(fallback.redisReserved()).isFalse();
        assertThat(fallback.strategy()).isEqualTo(DbAtomicQuotaGuard.STRATEGY);
    }

    @Test
    void uploadTemplateEnqueuesFailedCosCleanupKeysOnAbort() {
        COSClient cosClient = mock(COSClient.class);
        CosManager cosManager = new CosManager();
        CosClientConfig config = new CosClientConfig();
        config.setBucket("test-bucket");
        config.setHost("https://cos.invalid");
        ReflectionTestUtils.setField(cosManager, "config", config);
        ReflectionTestUtils.setField(cosManager, "cosClient", cosClient);

        ObjectCleanupService cleanupService = mock(ObjectCleanupService.class);
        FilePictureUpload uploader = new FilePictureUpload();
        ReflectionTestUtils.setField(uploader, "cosManager", cosManager);
        ReflectionTestUtils.setField(uploader, "objectCleanupService", cleanupService);
        ReflectionTestUtils.setField(uploader, "pictureFileValidator",
                new PictureFileValidator(new PictureUploadProperties()));

        when(cosClient.putObject(any(PutObjectRequest.class))).thenThrow(new IllegalStateException("put timeout"));
        doThrow(new IllegalStateException("delete failed")).when(cosClient).deleteObject(eq("test-bucket"), anyString());

        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a, 1, 2, 3};
        assertThatThrownBy(() -> uploader.uploadPicture(
                new MockMultipartFile("file", "abort.png", "image/png", png), "space/99"))
                .isInstanceOf(BusinessException.class);

        verify(cleanupService).enqueueRequiresNew(eq("UPLOAD_ABORT"), argThat(keys -> keys.size() == 2));
    }
}
