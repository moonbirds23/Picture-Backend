package com.moonbird.picturebackend;

import cn.dev33.satoken.dao.SaTokenDao;
import cn.dev33.satoken.dao.SaTokenDaoDefaultImpl;
import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.mapper.PictureMapper;
import com.moonbird.picturebackend.mapper.SpaceUserMapper;
import com.moonbird.picturebackend.manager.auth.StpKit;
import com.moonbird.picturebackend.manager.upload.FilePictureUpload;
import com.moonbird.picturebackend.model.dto.file.UploadPictureResult;
import com.moonbird.picturebackend.model.dto.picture.PictureUploadRequest;
import com.moonbird.picturebackend.model.dto.space.SpaceAddRequest;
import com.moonbird.picturebackend.model.dto.space.analyze.SpaceCategoryAnalyzeRequest;
import com.moonbird.picturebackend.model.dto.space.analyze.SpaceRankAnalyzeRequest;
import com.moonbird.picturebackend.model.dto.space.analyze.SpaceUserAnalyzeRequest;
import com.moonbird.picturebackend.model.entity.Picture;
import com.moonbird.picturebackend.model.entity.Space;
import com.moonbird.picturebackend.model.entity.SpaceUser;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.model.enums.PictureReviewStatusEnum;
import com.moonbird.picturebackend.service.PictureLifecycleService;
import com.moonbird.picturebackend.service.PictureService;
import com.moonbird.picturebackend.service.SpaceAnalyzeService;
import com.moonbird.picturebackend.service.SpaceService;
import com.moonbird.picturebackend.service.UserService;
import com.qcloud.cos.COSClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import jakarta.annotation.Resource;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.flyway.enabled=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "RUN_EXTERNAL_INTEGRATION_TESTS", matches = "true")
@Transactional
@Import(PostgresCoreIntegrationTest.InMemorySaTokenConfig.class)
class PostgresCoreIntegrationTest {

    @TestConfiguration
    static class InMemorySaTokenConfig {

        @Bean
        @Primary
        SaTokenDao saTokenDao() {
            return new SaTokenDaoDefaultImpl();
        }
    }

    @MockitoBean
    private COSClient cosClient;

    @MockitoBean
    private FilePictureUpload filePictureUpload;

    @Resource
    private UserService userService;

    @Resource
    private MockMvc mockMvc;

    @Resource
    private SpaceService spaceService;

    @Resource
    private SpaceAnalyzeService spaceAnalyzeService;

    @Resource
    private PictureMapper pictureMapper;

    @Resource
    private PictureService pictureService;

    @Resource
    private PictureLifecycleService pictureLifecycleService;

    @Resource
    private com.moonbird.picturebackend.service.ObjectCleanupService objectCleanupService;

    @Resource
    private com.moonbird.picturebackend.manager.CosManager cosManager;

    @Resource
    private SpaceUserMapper spaceUserMapper;

    @Resource
    private JdbcTemplate jdbcTemplate;

    @Resource
    private com.moonbird.picturebackend.mapper.UserMapper userMapper;

    @Test
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void revocationFailureKeepsCommittedVersionAndAudit() {
        User admin=register("d_admin");promoteAdmin(admin);
        User target=register("d_target");
        var identity=org.mockito.Mockito.spy(new com.moonbird.picturebackend.service.IdentityService(
                userMapper,jdbcTemplate,new org.springframework.transaction.support.TransactionTemplate(transactionManager)));
        org.mockito.Mockito.doReturn(admin).when(identity).requireCurrent();
        try(var stp=org.mockito.Mockito.mockStatic(cn.dev33.satoken.stp.StpUtil.class)) {
            stp.when(()->cn.dev33.satoken.stp.StpUtil.logout(target.getId()))
                    .thenThrow(new org.springframework.data.redis.RedisConnectionFailureException("injected outage"));
            assertThatThrownBy(()->identity.changeSecurity(target.getId(),"status","DISABLED"))
                    .isInstanceOf(org.springframework.data.redis.RedisConnectionFailureException.class);
        }
        User persisted=userService.getById(target.getId());
        assertThat(persisted.getStatus()).isEqualTo("DISABLED");
        assertThat(persisted.getAuthVersion()).isEqualTo(target.getAuthVersion()+1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM core.user_security_audit WHERE target_user_id=?",Long.class,target.getId())).isEqualTo(1L);
    }

    @Test
    void migratesCoreSchemaAndSupportsCoreMapperRoundTrip() throws Exception {
        String account = "stageb" + System.nanoTime();
        Long userId = userService.userRegister(account, "stage-b-password", "stage-b-password");
        User user = userService.getById(userId);
        assertThat(user).isNotNull();
        assertThat(user.getUserAccount()).isEqualTo(account);
        assertThat(user.getPasswordHash()).isEqualTo(user.getUserPassword());
        assertThat(user.getDisplayName()).isEqualTo("无名");
        assertThat(user.getRole()).isEqualTo("USER");
        assertThat(user.getStatus()).isEqualTo("ACTIVE");

        try {
            mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"account":"%s","password":"stage-b-password"}
                                    """.formatted(account)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0))
                    .andExpect(jsonPath("$.data.user.account").value(account));
        } finally {
            StpKit.SPACE.logout(userId);
        }

        SpaceAddRequest spaceAddRequest = new SpaceAddRequest();
        spaceAddRequest.setSpaceName("stage-b-space");
        Long spaceId = spaceService.addSpace(spaceAddRequest, user);
        Space space = spaceService.getById(spaceId);
        assertThat(space).isNotNull();
        assertThat(space.getSpaceName()).isEqualTo("stage-b-space");
        assertThat(space.getOwnerUserId()).isEqualTo(userId);
        assertThat(space.getName()).isEqualTo("stage-b-space");
        assertThat(space.getSpaceKind()).isEqualTo("PERSONAL");

        Picture picture = new Picture();
        picture.setObjectKey("picture/stage-b.png");
        picture.setPicHash(sha256("stage-b".getBytes()));
        picture.setName("stage-b-picture");
        picture.setCategory("integration");
        picture.setTags("[\"stage-c\"]");
        picture.setPicSize(128L);
        picture.setUserId(userId);
        picture.setSpaceId(space.getId());
        picture.setReviewState("NOT_SUBMITTED");
        assertThat(pictureMapper.insert(picture)).isEqualTo(1);
        Picture persistedPicture = pictureMapper.selectById(picture.getId());
        assertThat(persistedPicture.getSpaceId()).isEqualTo(space.getId());
        assertThat(persistedPicture.getOwnerUserId()).isEqualTo(userId);
        assertThat(persistedPicture.getObjectKey()).isEqualTo(picture.getObjectKey());
        assertThat(persistedPicture.getPicHash()).hasSize(64);
        assertThat(persistedPicture.getVisibility()).isEqualTo("PRIVATE");
        assertThat(persistedPicture.getReviewState()).isEqualTo("NOT_SUBMITTED");
        assertThat(persistedPicture.getTags()).isEqualTo("[\"stage-c\"]");

        SpaceUser spaceUser = new SpaceUser();
        spaceUser.setSpaceId(space.getId());
        spaceUser.setUserId(userId);
        spaceUser.setSpaceRole("admin");
        assertThat(spaceUserMapper.insert(spaceUser)).isEqualTo(1);
        assertThat(spaceUserMapper.selectById(spaceUser.getId()).getUserId()).isEqualTo(userId);

        user.setUserRole("admin");
        SpaceCategoryAnalyzeRequest categoryRequest = new SpaceCategoryAnalyzeRequest();
        categoryRequest.setQueryAll(true);
        assertThat(spaceAnalyzeService.getSpaceCategoryAnalyze(categoryRequest, user))
                .anySatisfy(item -> {
                    assertThat(item.getCategory()).isEqualTo("integration");
                    assertThat(item.getTotalSize()).isEqualTo(128L);
                });

        SpaceUserAnalyzeRequest userAnalyzeRequest = new SpaceUserAnalyzeRequest();
        userAnalyzeRequest.setQueryAll(true);
        userAnalyzeRequest.setUserId(userId);
        userAnalyzeRequest.setTimeDimension("day");
        assertThat(spaceAnalyzeService.getSpaceUserAnalyze(userAnalyzeRequest, user)).hasSize(1);

        assertThat(spaceAnalyzeService.getRankAnalyze(new SpaceRankAnalyzeRequest(), user))
                .extracting(Space::getId)
                .contains(spaceId);
    }

    @Test
    void persistsObjectKeysAndDeduplicatesUploadsPerOwner() {
        String account = "stagec" + System.nanoTime();
        Long userId = userService.userRegister(account, "stage-c-password", "stage-c-password");
        User user = userService.getById(userId);

        UploadPictureResult upload = new UploadPictureResult();
        upload.setUrl("https://cos.invalid/picture/test.webp");
        upload.setThumbnailUrl("https://cos.invalid/picture/test-thumbnail.webp");
        upload.setObjectKey("picture/test.webp");
        upload.setThumbnailObjectKey("picture/test-thumbnail.webp");
        upload.setPicHash("a".repeat(64));
        upload.setPicName("test");
        upload.setPicSize(64L);
        upload.setPicWidth(8);
        upload.setPicHeight(8);
        upload.setPicScale(1D);
        upload.setPicFormat("webp");
        when(filePictureUpload.uploadPicture(any(), anyString())).thenReturn(upload);

        PictureUploadRequest request = new PictureUploadRequest();
        MockMultipartFile multipartFile = new MockMultipartFile(
                "file", "test.png", "image/png", new byte[]{1, 2, 3});
        Long firstId = pictureService.uploadPicture(multipartFile, request, user).getId();
        Long duplicateId = pictureService.uploadPicture(multipartFile, request, user).getId();

        assertThat(duplicateId).isEqualTo(firstId);
        Picture persisted = pictureMapper.selectById(firstId);
        assertThat(persisted.getObjectKey()).isEqualTo("picture/test.webp");
        assertThat(persisted.getPicHash()).isEqualTo("a".repeat(64));
        assertThat(persisted.getSourceType()).isEqualTo("UPLOAD");
        assertThat(persisted.getVisibility()).isEqualTo("PRIVATE");
        assertThat(persisted.getReviewState()).isEqualTo("NOT_SUBMITTED");
        verify(cosClient, times(2)).deleteObject(anyString(), anyString());
    }

    // ------------------------------------------------------------------
    // Stage C: lifecycle state machine, review history, favorites,
    // public gallery and internal generated-picture persistence.
    // ------------------------------------------------------------------

    @Test
    void publishOnlyByOwnerAndOnlyFromNotSubmittedOrRejected() {
        User owner = register("c3pub-owner");
        User other = register("c3pub-other");
        Picture picture = insertPicture(owner.getId(), "PRIVATE", "NOT_SUBMITTED", "pub-owner");

        Picture published = pictureLifecycleService.publish(picture.getId(), owner);
        assertThat(published.getVisibility()).isEqualTo("PUBLIC");
        assertThat(published.getReviewState()).isEqualTo("PENDING");

        // Non-owner cannot publish and cannot distinguish it from a missing resource.
        assertThatThrownBy(() -> pictureLifecycleService.publish(picture.getId(), other))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.NOT_FOUND_ERROR.getCode()));

        // Already PENDING cannot be published again.
        assertThatThrownBy(() -> pictureLifecycleService.publish(picture.getId(), owner))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.CONFLICT_ERROR.getCode()));
    }

    @Test
    void reviewIsAdminOnlyPendingOnlyAndWritesImmutableHistory() {
        User admin = register("c3rev-admin");
        promoteAdmin(admin);
        User normal = register("c3rev-normal");
        Picture picture = insertPicture(normal.getId(), "PUBLIC", "PENDING", "rev-picture");

        // Normal user cannot review.
        assertThatThrownBy(() -> pictureLifecycleService.review(picture.getId(), "APPROVED", null, normal, "k-rev-1"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.FORBIDDEN_ERROR.getCode()));

        Picture approved = pictureLifecycleService.review(picture.getId(), "APPROVED", "ok", admin, "k-rev-1");
        assertThat(approved.getReviewState()).isEqualTo("APPROVED");
        assertThat(approved.getVisibility()).isEqualTo("PUBLIC");
        assertThat(reviewHistoryCount(picture.getId())).isEqualTo(1);

        // Idempotent replay of the identical request returns the same resource and adds no history.
        Picture replay = pictureLifecycleService.review(picture.getId(), "APPROVED", "ok", admin, "k-rev-1");
        assertThat(replay.getId()).isEqualTo(picture.getId());
        assertThat(reviewHistoryCount(picture.getId())).isEqualTo(1);

        // Same key, different request -> conflict.
        assertThatThrownBy(() -> pictureLifecycleService.review(picture.getId(), "REJECTED", "no", admin, "k-rev-1"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.CONFLICT_ERROR.getCode()));

        // A non-PENDING picture cannot be reviewed with a new key.
        assertThatThrownBy(() -> pictureLifecycleService.review(picture.getId(), "REJECTED", "no", admin, "k-rev-2"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.CONFLICT_ERROR.getCode()));
    }

    @Test
    void rejectionKeepsPublicVisibilityAndAllowsResubmit() {
        User admin = register("c3rej-admin");
        promoteAdmin(admin);
        User owner = register("c3rej-owner");
        Picture picture = insertPicture(owner.getId(), "PUBLIC", "PENDING", "rej-picture");

        Picture rejected = pictureLifecycleService.review(picture.getId(), "REJECTED", "blurry", admin, "k-rej-1");
        assertThat(rejected.getReviewState()).isEqualTo("REJECTED");
        assertThat(rejected.getVisibility()).isEqualTo("PUBLIC");

        Picture resubmitted = pictureLifecycleService.publish(picture.getId(), owner);
        assertThat(resubmitted.getReviewState()).isEqualTo("PENDING");
        assertThat(resubmitted.getVisibility()).isEqualTo("PUBLIC");
        assertThat(reviewHistoryCount(picture.getId())).isEqualTo(1);
    }

    @Test
    void favoriteAndUnfavoriteAreIdempotentAndNonEnumerating() {
        User owner = register("c3fav-owner");
        User user = register("c3fav-user");
        Picture approved = insertPicture(owner.getId(), "PUBLIC", "APPROVED", "fav-approved");
        Picture privatePic = insertPicture(owner.getId(), "PRIVATE", "NOT_SUBMITTED", "fav-private");

        // Favorite twice -> single relation row.
        pictureLifecycleService.favorite(approved.getId(), user);
        pictureLifecycleService.favorite(approved.getId(), user);
        assertThat(favoriteCount(user.getId(), approved.getId())).isEqualTo(1);

        // Unfavorite twice -> relation removed, both succeed.
        pictureLifecycleService.unfavorite(approved.getId(), user);
        pictureLifecycleService.unfavorite(approved.getId(), user);
        assertThat(favoriteCount(user.getId(), approved.getId())).isZero();

        // Private non-owned picture cannot be favorited (non-enumerable).
        assertThatThrownBy(() -> pictureLifecycleService.favorite(privatePic.getId(), user))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.NOT_FOUND_ERROR.getCode()));

        // Unfavorite on a private picture the user never favorited also non-enumerable.
        assertThatThrownBy(() -> pictureLifecycleService.unfavorite(privatePic.getId(), user))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.NOT_FOUND_ERROR.getCode()));
    }

    @Test
    void publicGalleryOnlyListsPublicApprovedUndeleted() throws Exception {
        User owner = register("c3pub-owner");
        insertPicture(owner.getId(), "PUBLIC", "APPROVED", "pub-1");
        insertPicture(owner.getId(), "PUBLIC", "PENDING", "pub-2");
        insertPicture(owner.getId(), "PRIVATE", "NOT_SUBMITTED", "pub-3");
        Picture deleted = insertPicture(owner.getId(), "PUBLIC", "APPROVED", "pub-4");
        pictureService.removeById(deleted.getId());

        mockMvc.perform(get("/api/v1/pictures/public"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.records.length()").value(1))
                .andExpect(jsonPath("$.data.records[0].name").value("p-pub-1"));
    }

    @Test
    void internalGeneratedPersistsPrivateNotSubmittedAiGeneratedAndIsIdempotent() throws Exception {
        User actor = register("c3gen-actor");
        byte[] content = new byte[]{10, 20, 30, 40};
        MockMultipartFile file = new MockMultipartFile("file", "gen.png", "image/png", content);

        UploadPictureResult upload = new UploadPictureResult();
        upload.setUrl("https://cos.invalid/picture/gen.webp");
        upload.setThumbnailUrl("https://cos.invalid/picture/gen-thumbnail.webp");
        upload.setObjectKey("picture/gen.webp");
        upload.setThumbnailObjectKey("picture/gen-thumbnail.webp");
        upload.setPicHash("b".repeat(64));
        upload.setPicName("gen");
        upload.setPicSize(64L);
        upload.setPicWidth(8);
        upload.setPicHeight(8);
        upload.setPicScale(1D);
        upload.setPicFormat("webp");
        when(filePictureUpload.uploadPicture(any(), anyString())).thenReturn(upload);

        // Missing token is rejected by the controller.
        mockMvc.perform(multipart("/internal/v1/pictures/generated").file(file)
                        .param("name", "gen")
                        .header("X-Actor-User-Id", String.valueOf(actor.getId()))
                        .header("X-Idempotency-Key", "gen-key-1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN_ERROR.getCode()));

        String actorToken=token(actor);
        mockMvc.perform(multipart("/internal/v1/pictures/generated").file(file)
                        .param("name","gen-http")
                        .header("Authorization","Bearer "+actorToken)
                        .header("X-Internal-Token","test-internal-token")
                        .header("X-Actor-User-Id",String.valueOf(actor.getId()+1))
                        .header("X-Idempotency-Key","gen-http-wrong-actor"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN_ERROR.getCode()));

        mockMvc.perform(multipart("/internal/v1/pictures/generated").file(file)
                        .param("name","gen-http")
                        .header("Authorization","Bearer "+actorToken)
                        .header("X-Internal-Token","test-internal-token")
                        .header("X-Actor-User-Id",String.valueOf(actor.getId()))
                        .header("X-Idempotency-Key","gen-http-key"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0));
        mockMvc.perform(get("/internal/v1/pictures/generated/status")
                        .header("Authorization","Bearer "+actorToken)
                        .header("X-Internal-Token","test-internal-token")
                        .header("X-Actor-User-Id",actor.getId())
                        .header("X-Idempotency-Key","gen-http-key"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.pictureId").isString());

        // Wrong token is rejected.
        mockMvc.perform(multipart("/internal/v1/pictures/generated").file(file)
                        .param("name", "gen")
                        .header("X-Internal-Token", "wrong-token")
                        .header("X-Actor-User-Id", String.valueOf(actor.getId()))
                        .header("X-Idempotency-Key", "gen-key-1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN_ERROR.getCode()));

        // Valid request persists PRIVATE + NOT_SUBMITTED + AI_GENERATED.
        Picture generated = pictureLifecycleService.createGenerated(file, "gen", null, actor, "gen-key-1");
        Picture persisted = pictureMapper.selectById(generated.getId());
        assertThat(persisted.getVisibility()).isEqualTo("PRIVATE");
        assertThat(persisted.getReviewState()).isEqualTo("NOT_SUBMITTED");
        assertThat(persisted.getSourceType()).isEqualTo("AI_GENERATED");
        assertThat(persisted.getOwnerUserId()).isEqualTo(actor.getId());

        // Same key + same request returns the same picture.
        Picture replay = pictureLifecycleService.createGenerated(file, "gen", null, actor, "gen-key-1");
        assertThat(replay.getId()).isEqualTo(generated.getId());

        // Same key + different request (different bytes) -> conflict.
        MockMultipartFile otherFile = new MockMultipartFile("file", "gen.png", "image/png", new byte[]{99});
        assertThatThrownBy(() -> pictureLifecycleService.createGenerated(otherFile, "gen", null, actor, "gen-key-1"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.CONFLICT_ERROR.getCode()));
    }

    @Test
    void internalGeneratedDoesNotRewriteExistingUploadSourceOnHashHit() throws Exception {
        User actor = register("c3gen-dedupe");
        byte[] content = new byte[]{1, 2, 3, 4, 5};
        String contentHash = sha256(content);

        Picture existing = new Picture();
        existing.setUrl("https://example.invalid/dedupe.png");
        existing.setName("p-dedupe");
        existing.setUserId(actor.getId());
        existing.setOwnerUserId(actor.getId());
        existing.setObjectKey("picture/dedupe.png");
        existing.setPicHash(contentHash);
        existing.setSourceType("UPLOAD");
        existing.setStorageLocation("MAIN");
        existing.setVisibility("PRIVATE");
        existing.setReviewState("NOT_SUBMITTED");
        pictureMapper.insert(existing);

        MockMultipartFile file = new MockMultipartFile("file", "gen.png", "image/png", content);
        Picture returned = pictureLifecycleService.createGenerated(file, "gen", null, actor, "gen-dedupe-key");

        assertThat(returned.getId()).isEqualTo(existing.getId());
        Picture persisted = pictureMapper.selectById(existing.getId());
        assertThat(persisted.getSourceType()).isEqualTo("UPLOAD");
    }

    @Test
    void internalExternalImportRequiresTrustedIdentityAndPersistsOnlyValidatedBytes() throws Exception {
        User actor = register("external-import-owner");
        User other = register("external-import-other");
        byte[] content = new byte[]{21, 22, 23, 24};
        MockMultipartFile file = new MockMultipartFile("file", "pexels.jpg", "image/jpeg", content);

        UploadPictureResult upload = new UploadPictureResult();
        upload.setUrl("https://cos.invalid/picture/pexels.jpg");
        upload.setThumbnailUrl("https://cos.invalid/picture/pexels-thumb.webp");
        upload.setObjectKey("picture/pexels.jpg");
        upload.setThumbnailObjectKey("picture/pexels-thumb.webp");
        upload.setPicHash("c".repeat(64));
        upload.setPicName("pexels");
        upload.setPicSize((long) content.length);
        upload.setPicWidth(16);
        upload.setPicHeight(9);
        upload.setPicScale(1.78D);
        upload.setPicFormat("jpeg");
        when(filePictureUpload.uploadPicture(any(), anyString())).thenReturn(upload);

        String actorToken = token(actor);
        mockMvc.perform(multipart("/internal/v1/pictures/imported").file(file)
                        .param("provider", "PEXELS").param("assetId", "3099154")
                        .header("Authorization", "Bearer " + actorToken)
                        .header("X-Actor-User-Id", actor.getId())
                        .header("X-Idempotency-Key", "pexels-no-internal"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN_ERROR.getCode()));

        mockMvc.perform(multipart("/internal/v1/pictures/imported").file(file)
                        .param("provider", "PEXELS").param("assetId", "3099154")
                        .header("Authorization", "Bearer " + actorToken)
                        .header("X-Internal-Token", "test-internal-token")
                        .header("X-Actor-User-Id", other.getId())
                        .header("X-Idempotency-Key", "pexels-wrong-actor"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN_ERROR.getCode()));

        mockMvc.perform(multipart("/internal/v1/pictures/imported").file(file)
                        .param("provider", "https://attacker.invalid/image.jpg")
                        .param("assetId", "3099154")
                        .header("Authorization", "Bearer " + actorToken)
                        .header("X-Internal-Token", "test-internal-token")
                        .header("X-Actor-User-Id", actor.getId())
                        .header("X-Idempotency-Key", "pexels-invalid-provider"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));

        Picture imported = pictureLifecycleService.createImported(
                file, "pexels", "3099154", "Pexels asset", null, actor, "pexels-import-key");
        Picture persisted = pictureMapper.selectById(imported.getId());
        assertThat(persisted.getOwnerUserId()).isEqualTo(actor.getId());
        assertThat(persisted.getSourceType()).isEqualTo("URL_IMPORT");
        assertThat(persisted.getVisibility()).isEqualTo("PRIVATE");
        assertThat(persisted.getReviewState()).isEqualTo("NOT_SUBMITTED");

        Picture replay = pictureLifecycleService.createImported(
                file, "PEXELS", "3099154", "Pexels asset", null, actor, "pexels-import-key");
        assertThat(replay.getId()).isEqualTo(imported.getId());
        assertThatThrownBy(() -> pictureLifecycleService.createImported(
                file, "PEXELS", "999", "Pexels asset", null, actor, "pexels-import-key"))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getCode()).isEqualTo(ErrorCode.CONFLICT_ERROR.getCode()));
        assertThatThrownBy(() -> pictureLifecycleService.createImported(
                file, "PEXELS", "3099154", "Pexels asset", null, other, "pexels-import-key"))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getCode()).isEqualTo(ErrorCode.CONFLICT_ERROR.getCode()));
    }

    // ------------------------------------------------------------------
    // Stage D stage-two contract: thumbnail endpoint, per-actor favorite
    // state and owner/admin-only review message on the resource VO.
    // ------------------------------------------------------------------

    // NOTE on auth headers: the external endpoints resolve the actor through
    // StpUtil.getTokenValue(). SharedLoginConfig (Authorization/Bearer) is
    // @Profile("!test"), so under the "test" profile Sa-Token falls back to its
    // default token-name "satoken"; authenticated requests therefore present the
    // raw token in a "satoken" header here.

    @Test
    void thumbnailEndpointStreamsThumbnailWhenAuthorizedAndIsNonEnumerating() throws Exception {
        User owner = register("th-owner");
        User other = register("th-other");
        Picture own = insertPicture(owner.getId(), "PRIVATE", "NOT_SUBMITTED", "thumb-own");
        own.setThumbnailObjectKey(cosManager.thumbnailKey(own.getObjectKey()));
        pictureMapper.updateById(own);
        Picture approved = insertPicture(owner.getId(), "PUBLIC", "APPROVED", "thumb-ok");
        approved.setThumbnailObjectKey(cosManager.thumbnailKey(approved.getObjectKey()));
        pictureMapper.updateById(approved);

        var object = new com.qcloud.cos.model.COSObject();
        var metadata = new com.qcloud.cos.model.ObjectMetadata();
        metadata.setContentType("image/webp");
        object.setObjectMetadata(metadata);
        object.setObjectContent(new com.qcloud.cos.model.COSObjectInputStream(
                new java.io.ByteArrayInputStream(new byte[]{1, 2, 3}),
                org.mockito.Mockito.mock(org.apache.http.client.methods.HttpRequestBase.class)));
        when(cosClient.getObject(org.mockito.ArgumentMatchers.any(com.qcloud.cos.model.GetObjectRequest.class)))
                .thenReturn(object);

        // Authorized owner can fetch a PRIVATE picture thumbnail: correct content type and bytes.
        mockMvc.perform(get("/api/v1/pictures/" + own.getId() + "/thumbnail")
                        .header("satoken", token(owner)))
                .andExpect(status().isOk())
                .andExpect(result -> assertThat(result.getResponse().getContentType()).startsWith("image/webp"))
                .andExpect(result -> assertThat(result.getResponse().getContentAsByteArray()).containsExactly(1, 2, 3));

        // Anonymous access to an APPROVED PUBLIC thumbnail is also served.
        mockMvc.perform(get("/api/v1/pictures/" + approved.getId() + "/thumbnail"))
                .andExpect(status().isOk())
                .andExpect(result -> assertThat(result.getResponse().getContentType()).startsWith("image/webp"));

        // Unauthorized actor cannot distinguish a hidden picture from a missing one (40400).
        mockMvc.perform(get("/api/v1/pictures/" + own.getId() + "/thumbnail")
                        .header("satoken", token(other)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.NOT_FOUND_ERROR.getCode()));

        // Nonexistent picture is equally non-enumerable.
        mockMvc.perform(get("/api/v1/pictures/999999999/thumbnail")
                        .header("satoken", token(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.NOT_FOUND_ERROR.getCode()));
    }

    @Test
    void resourceVoFavoritedReflectsCurrentActorAndAnonymousIsAlwaysFalse() throws Exception {
        User owner = register("fav-owner");
        User user = register("fav-user");
        Picture pub = insertPicture(owner.getId(), "PUBLIC", "APPROVED", "fav-pub");

        // Single-picture favorite probe after favorite/unfavorite.
        pictureLifecycleService.favorite(pub.getId(), user);
        String userToken = token(user);
        mockMvc.perform(get("/api/v1/pictures/" + pub.getId())
                        .header("satoken", userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.favorited").value(true));
        pictureLifecycleService.unfavorite(pub.getId(), user);
        mockMvc.perform(get("/api/v1/pictures/" + pub.getId())
                        .header("satoken", userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.favorited").value(false));

        // Anonymous access to an APPROVED PUBLIC picture reports favorited=false.
        mockMvc.perform(get("/api/v1/pictures/" + pub.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.favorited").value(false));

        // The list batches the favorite lookup: a favorited owned picture is reported true.
        User listOwner = register("favlist-owner");
        Picture own = insertPicture(listOwner.getId(), "PRIVATE", "NOT_SUBMITTED", "favlist");
        pictureLifecycleService.favorite(own.getId(), listOwner);
        String listOwnerToken = token(listOwner);
        mockMvc.perform(get("/api/v1/pictures")
                        .header("satoken", listOwnerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records.length()").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(own.getId()))
                .andExpect(jsonPath("$.data.records[0].favorited").value(true));
        pictureLifecycleService.unfavorite(own.getId(), listOwner);
        mockMvc.perform(get("/api/v1/pictures")
                        .header("satoken", listOwnerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records[0].favorited").value(false));
    }

    @Test
    void resourceVoReviewMessageVisibleOnlyToOwnerOrAdmin() throws Exception {
        User admin = register("rm-admin");
        promoteAdmin(admin);
        User owner = register("rm-owner");
        User other = register("rm-other");
        Picture p = insertPicture(owner.getId(), "PUBLIC", "PENDING", "rm-picture");
        pictureLifecycleService.review(p.getId(), "REJECTED", "blurry", admin, "rm-reject-key");
        pictureLifecycleService.publish(p.getId(), owner);
        pictureLifecycleService.review(p.getId(), "APPROVED", "looks good now", admin, "rm-approve-key");

        // Owner sees the latest review message.
        mockMvc.perform(get("/api/v1/pictures/" + p.getId())
                        .header("satoken", token(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reviewMessage").value("looks good now"));

        // A non-owner who may view the APPROVED PUBLIC picture still sees null reviewMessage.
        mockMvc.perform(get("/api/v1/pictures/" + p.getId())
                        .header("satoken", token(other)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.favorited").value(false))
                .andExpect(jsonPath("$.data.reviewMessage").value(org.hamcrest.Matchers.nullValue()));
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    @Resource
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Test
    void outerTransactionRollbackCompensatesUploadedObjects() {
        UploadPictureResult upload = new UploadPictureResult();
        upload.setUrl("https://cos.invalid/picture/rollback.png");
        upload.setObjectKey("picture/rollback.png");
        upload.setThumbnailObjectKey("picture/rollback.png.thumbnail.webp");
        upload.setPicHash("b".repeat(64));
        upload.setPicName("rollback");
        upload.setPicSize(3L);
        upload.setPicWidth(8);
        upload.setPicHeight(8);
        upload.setPicScale(1D);
        upload.setPicFormat("png");
        when(filePictureUpload.uploadPicture(org.mockito.ArgumentMatchers.any(), anyString())).thenReturn(upload);
        var outer = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        outer.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        java.util.concurrent.atomic.AtomicReference<Long> createdId = new java.util.concurrent.atomic.AtomicReference<>();
        outer.executeWithoutResult(status -> {
            User actor = register("rollback");
            createdId.set(pictureService.uploadPicture(new MockMultipartFile(
                    "file", "test.png", "image/png", new byte[]{1, 2, 3}), new PictureUploadRequest(), actor).getId());
            org.mockito.Mockito.verify(cosClient, org.mockito.Mockito.never()).deleteObject(anyString(), anyString());
            status.setRollbackOnly();
        });
        assertThat(pictureMapper.selectById(createdId.get())).isNull();
        org.mockito.Mockito.verify(cosClient).deleteObject(anyString(), org.mockito.ArgumentMatchers.eq("picture/rollback.png"));
        org.mockito.Mockito.verify(cosClient).deleteObject(anyString(),
                org.mockito.ArgumentMatchers.eq("picture/rollback.png.thumbnail.webp"));
    }

    @Test
    void oneLiveReferenceProtectsObjectFromCleanup() {
        User owner = register("cleanup-ref");
        Picture live = insertPicture(owner.getId(), "PRIVATE", "NOT_SUBMITTED", "protected");
        // Call target synchronously: assertions must not race @Async.
        var target = org.springframework.test.util.AopTestUtils
                .<com.moonbird.picturebackend.service.impl.PictureServiceImpl>getUltimateTargetObject(pictureService);
        target.clearPicture(live);
        org.mockito.Mockito.verify(cosClient, org.mockito.Mockito.never()).deleteObject(anyString(), anyString());
    }

    @Test
    void batchUrlImportIsDisabledBeforeAnyFetch() {
        assertThatThrownBy(() -> pictureService.uploadPictureByBatch(null, null))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getCode()).isEqualTo(40300));
    }

    @Test
    void unchangedEditKeepsApprovalAndRealEditRequiresReview() {
        User owner=register("edit_boundary");
        Picture p=insertPicture(owner.getId(),"PUBLIC","APPROVED","unchanged");
        var identity=org.mockito.Mockito.mock(com.moonbird.picturebackend.service.IdentityService.class);
        when(identity.requireCurrent()).thenReturn(owner);
        var controller=new com.moonbird.picturebackend.controller.PictureResourceController(identity,
                authorization,pictureService,jdbcTemplate,
                new org.springframework.transaction.support.TransactionTemplate(transactionManager),null);
        controller.edit(p.getId(),new com.moonbird.picturebackend.controller.PictureResourceController.Edit(null,null,null,null));
        controller.edit(p.getId(),new com.moonbird.picturebackend.controller.PictureResourceController.Edit(p.getName(),null,null,List.of()));
        assertThat(pictureService.getById(p.getId()).getReviewState()).isEqualTo("APPROVED");
        controller.edit(p.getId(),new com.moonbird.picturebackend.controller.PictureResourceController.Edit("changed",null,null,null));
        assertThat(pictureService.getById(p.getId()).getReviewState()).isEqualTo("PENDING");
    }

    @Test
    void durableCleanupRetriesAfterFailureAndIsIdempotent() {
        String key="picture/retry-"+System.nanoTime()+".png";
        org.mockito.Mockito.doThrow(new IllegalStateException("cos unavailable"))
                .doNothing().when(cosClient).deleteObject(anyString(),org.mockito.ArgumentMatchers.eq(key));
        objectCleanupService.enqueue("TEST",key);
        objectCleanupService.processKeys(key);
        assertThat(jdbcTemplate.queryForMap("SELECT status,attempt_count FROM core.object_cleanup_task WHERE object_key=?",key))
                .containsEntry("status","PENDING").containsEntry("attempt_count",1);
        jdbcTemplate.update("UPDATE core.object_cleanup_task SET next_attempt_at=now() WHERE object_key=?",key);
        objectCleanupService.processDue();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM core.object_cleanup_task WHERE object_key=?",String.class,key))
                .isEqualTo("DONE");
        objectCleanupService.processDue();
        org.mockito.Mockito.verify(cosClient,org.mockito.Mockito.times(2)).deleteObject(anyString(),org.mockito.ArgumentMatchers.eq(key));
    }

    @Test
    void cleanupRetainsLiveReferenceAndCanBeReenqueuedAfterDeletion() {
        User owner=register("cleanup-retain");
        Picture live=insertPicture(owner.getId(),"PRIVATE","NOT_SUBMITTED","retained-"+System.nanoTime());
        String key=live.getObjectKey();
        objectCleanupService.enqueue("TEST",key);objectCleanupService.processKeys(key);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM core.object_cleanup_task WHERE object_key=?",String.class,key))
                .isEqualTo("RETAINED");
        verify(cosClient,org.mockito.Mockito.never()).deleteObject(anyString(),org.mockito.ArgumentMatchers.eq(key));
        pictureService.removeById(live.getId());
        objectCleanupService.enqueue("TEST_AFTER_DELETE",key);objectCleanupService.processKeys(key);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM core.object_cleanup_task WHERE object_key=?",String.class,key))
                .isEqualTo("DONE");
        verify(cosClient).deleteObject(anyString(),org.mockito.ArgumentMatchers.eq(key));
    }

    @Test
    void internalGalleryFinalAuthorizationAndContentUseCurrentActor() throws Exception {
        User actor=register("gallery-actor"),other=register("gallery-other");
        Picture own=insertPicture(actor.getId(),"PRIVATE","NOT_SUBMITTED","own-auth");
        Picture forbidden=insertPicture(other.getId(),"PRIVATE","NOT_SUBMITTED","foreign-auth");
        Picture published=insertPicture(other.getId(),"PUBLIC","APPROVED","public-auth");
        String bearer=token(actor);
        mockMvc.perform(post("/internal/v1/pictures/batch-authorize")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization","Bearer "+bearer)
                        .header("X-Internal-Token","test-internal-token")
                        .header("X-Actor-User-Id",actor.getId())
                        .content("{\"pictureIds\":["+own.getId()+","+forbidden.getId()+","+published.getId()+"],\"operation\":\"REFERENCE\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].id").value(own.getId()))
                .andExpect(jsonPath("$.data[1].id").value(published.getId()));

        mockMvc.perform(post("/internal/v1/pictures/"+own.getId()+"/profile-status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization","Bearer "+bearer)
                        .header("X-Internal-Token","test-internal-token")
                        .header("X-Actor-User-Id",actor.getId())
                        .content("{\"sourceVersion\":1,\"profileStatus\":\"READY\",\"vectorStatus\":\"READY\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0));
        mockMvc.perform(post("/internal/v1/pictures/batch-authorize")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization","Bearer "+bearer)
                        .header("X-Internal-Token","test-internal-token")
                        .header("X-Actor-User-Id",actor.getId())
                        .content("{\"pictureIds\":["+own.getId()+"],\"operation\":\"REFERENCE\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].profileStatus").value("READY"))
                .andExpect(jsonPath("$.data[0].vectorStatus").value("READY"));
        mockMvc.perform(post("/internal/v1/pictures/"+own.getId()+"/profile-status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization","Bearer "+bearer)
                        .header("X-Internal-Token","test-internal-token")
                        .header("X-Actor-User-Id",actor.getId())
                        .content("{\"sourceVersion\":999,\"profileStatus\":\"READY\",\"vectorStatus\":\"READY\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(ErrorCode.CONFLICT_ERROR.getCode()));

        var object=new com.qcloud.cos.model.COSObject();
        var metadata=new com.qcloud.cos.model.ObjectMetadata();metadata.setContentType("image/png");object.setObjectMetadata(metadata);
        object.setObjectContent(new com.qcloud.cos.model.COSObjectInputStream(
                new java.io.ByteArrayInputStream(new byte[]{1,2,3}),
                org.mockito.Mockito.mock(org.apache.http.client.methods.HttpRequestBase.class)));
        when(cosClient.getObject(org.mockito.ArgumentMatchers.any(com.qcloud.cos.model.GetObjectRequest.class))).thenReturn(object);
        mockMvc.perform(get("/internal/v1/pictures/"+own.getId()+"/content")
                        .header("Authorization","Bearer "+bearer)
                        .header("X-Internal-Token","test-internal-token")
                        .header("X-Actor-User-Id",actor.getId()))
                .andExpect(status().isOk()).andExpect(result->assertThat(result.getResponse().getContentAsByteArray()).containsExactly(1,2,3));
        mockMvc.perform(get("/internal/v1/pictures/"+forbidden.getId()+"/content")
                        .header("Authorization","Bearer "+bearer)
                        .header("X-Internal-Token","test-internal-token")
                        .header("X-Actor-User-Id",actor.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.NOT_FOUND_ERROR.getCode()));
    }

    @Resource private com.moonbird.picturebackend.service.ResourceAuthorizationService authorization;

    @org.springframework.beans.factory.annotation.Autowired
    private com.moonbird.picturebackend.config.ContentSafetyProperties contentSafety;

    // ------------------------------------------------------------------
    // G3.1: personal / favorites / explicit recall scopes (launch-plan §5.2)
    // ------------------------------------------------------------------

    @Test
    void personalListScopeExcludesSpaceAndPublicPictures() throws Exception {
        User owner = register("g31-list-owner");
        User other = register("g31-list-other");
        Picture personal = insertPicture(owner.getId(), "PRIVATE", "NOT_SUBMITTED", "g31-personal");
        Long spaceId = createSpace("g31-space", owner);
        Picture inSpace = insertSpacePicture(owner.getId(), spaceId, "g31-in-space");
        Picture foreignPublic = insertPicture(other.getId(), "PUBLIC", "APPROVED", "g31-foreign-public");
        Picture deleted = insertPicture(owner.getId(), "PRIVATE", "NOT_SUBMITTED", "g31-deleted");
        pictureService.removeById(deleted.getId());

        // Default list = personal scope only: own, non-space, non-deleted.
        mockMvc.perform(get("/api/v1/pictures").header("satoken", token(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(personal.getId()));

        // The team-space picture never enters the space owner's personal list either.
        assertThat(jdbcTemplate.queryForObject("SELECT space_id FROM core.picture WHERE id=?", Long.class, inSpace.getId()))
                .isEqualTo(spaceId);

        // Cross-user反例: another user's list never exposes the personal picture, and the public
        // picture only appears in its own owner's personal scope.
        mockMvc.perform(get("/api/v1/pictures").header("satoken", token(other)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(foreignPublic.getId()));

        // Keyword filters compose with the personal scope and still cannot pull in space rows.
        mockMvc.perform(get("/api/v1/pictures").param("keyword", "g31-in-space").header("satoken", token(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void favoritesViewReturnsOwnPersonalAndForeignApprovedPublicFavorites() throws Exception {
        User owner = register("g31-fav-owner");
        User user = register("g31-fav-user");
        Picture ownPersonal = insertPicture(user.getId(), "PRIVATE", "NOT_SUBMITTED", "g31-fav-own");
        Picture foreignPublic = insertPicture(owner.getId(), "PUBLIC", "APPROVED", "g31-fav-public");
        Picture foreignPending = insertPicture(owner.getId(), "PUBLIC", "PENDING", "g31-fav-pending");
        Picture foreignPrivate = insertPicture(owner.getId(), "PRIVATE", "NOT_SUBMITTED", "g31-fav-private");
        Picture notFavorited = insertPicture(owner.getId(), "PUBLIC", "APPROVED", "g31-fav-nofav");
        moderate(foreignPublic.getId());

        pictureLifecycleService.favorite(ownPersonal.getId(), user);
        pictureLifecycleService.favorite(foreignPublic.getId(), user);
        // A non-owner cannot favorite a private or unreviewed picture at all: non-enumerable.
        assertThatThrownBy(() -> pictureLifecycleService.favorite(foreignPrivate.getId(), user))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.NOT_FOUND_ERROR.getCode()));
        assertThatThrownBy(() -> pictureLifecycleService.favorite(foreignPending.getId(), user))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.NOT_FOUND_ERROR.getCode()));

        // The favorites view returns exactly the actor's own personal favorite plus the foreign
        // public approved favorite; neither the unmoderated public picture nor a foreign private
        // picture leaks through the moderation gate.
        mockMvc.perform(get("/api/v1/pictures").param("favoritedOnly", "true").header("satoken", token(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[*].id").value(org.hamcrest.Matchers.containsInAnyOrder(
                        String.valueOf(ownPersonal.getId()), String.valueOf(foreignPublic.getId()))))
                .andExpect(jsonPath("$.data.records[*].id").value(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.hasItem(String.valueOf(foreignPrivate.getId())))))
                .andExpect(jsonPath("$.data.records[*].id").value(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.hasItem(String.valueOf(notFavorited.getId())))));

        // The default scope stays unchanged: favoriting does not widen the personal list.
        mockMvc.perform(get("/api/v1/pictures").header("satoken", token(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(ownPersonal.getId()));
    }

    @Test
    void internalCatalogRecallScopesStaySeparated() throws Exception {
        User actor = register("g31-cat-actor");
        User other = register("g31-cat-other");
        Picture own = insertPicture(actor.getId(), "PRIVATE", "NOT_SUBMITTED", "g31-cat-own");
        Picture ownFavorite = insertPicture(actor.getId(), "PRIVATE", "NOT_SUBMITTED", "g31-cat-own-fav");
        Long spaceId = createSpace("g31-cat-space", actor);
        Picture inSpace = insertSpacePicture(actor.getId(), spaceId, "g31-cat-space");
        Picture unmoderated = insertPicture(actor.getId(), "PRIVATE", "NOT_SUBMITTED", "g31-cat-unmoderated");
        Picture foreignPublic = insertPicture(other.getId(), "PUBLIC", "APPROVED", "g31-cat-public");
        Picture foreignPrivate = insertPicture(other.getId(), "PRIVATE", "NOT_SUBMITTED", "g31-cat-private");
        // Only moderated pictures may enter any catalog scope, mirroring requirePicture(REFERENCE).
        for (Picture picture : List.of(own, ownFavorite, inSpace, foreignPublic, foreignPrivate)) moderate(picture.getId());
        pictureLifecycleService.favorite(ownFavorite.getId(), actor);
        pictureLifecycleService.favorite(foreignPublic.getId(), actor);
        pictureLifecycleService.favorite(inSpace.getId(), actor);

        String bearer = token(actor);

        // PERSONAL_OWNED: own, moderated personal pictures only. No space row, no foreign row and
        // no unmoderated row (the shared moderation gate still applies to owner-owned pictures).
        assertThat(catalogIds(bearer, actor, "{\"offset\":0,\"limit\":50,\"scope\":\"PERSONAL_OWNED\"}"))
                .containsExactlyInAnyOrder(own.getId(), ownFavorite.getId())
                .doesNotContain(unmoderated.getId(), inSpace.getId(), foreignPublic.getId());

        // PERSONAL_FAVORITES: the actor's favorites over own personal + public approved pictures.
        // The favorited space picture and the foreign private picture stay out of this view.
        assertThat(catalogIds(bearer, actor, "{\"offset\":0,\"limit\":50,\"scope\":\"PERSONAL_FAVORITES\"}"))
                .containsExactlyInAnyOrder(ownFavorite.getId(), foreignPublic.getId());
        // The legacy favoritedOnly flag maps onto the same view.
        assertThat(catalogIds(bearer, actor, "{\"offset\":0,\"limit\":50,\"favoritedOnly\":true}"))
                .containsExactlyInAnyOrder(ownFavorite.getId(), foreignPublic.getId());

        // EXPLICIT_IDS: only the explicitly requested ids the actor is still authorized to
        // reference. The foreign private id is dropped and is not enumerable through the total
        // either, because that scope counts authorized rows instead of raw SQL matches.
        String explicit = "{\"offset\":0,\"limit\":50,\"scope\":\"EXPLICIT_IDS\",\"pictureIds\":["
                + own.getId() + "," + ownFavorite.getId() + "," + inSpace.getId() + "," + foreignPrivate.getId() + "]}";
        catalog(bearer, actor, explicit)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.records[*].id").value(org.hamcrest.Matchers.containsInAnyOrder(
                        String.valueOf(own.getId()), String.valueOf(ownFavorite.getId()), String.valueOf(inSpace.getId()))));
        assertThat(catalogIds(bearer, actor, explicit)).doesNotContain(foreignPrivate.getId());

        // Cross-user反例: another actor's explicit request for the same id gets nothing.
        assertThat(catalogIds(token(other), other,
                "{\"offset\":0,\"limit\":50,\"scope\":\"EXPLICIT_IDS\",\"pictureIds\":[" + own.getId() + "]}"))
                .isEmpty();

        // Invalid or missing scope input is rejected instead of silently widening the recall.
        catalog(bearer, actor, "{\"offset\":0,\"limit\":50,\"scope\":\"PUBLIC_MIX\"}").andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));
        catalog(bearer, actor, "{\"offset\":0,\"limit\":50,\"scope\":\"EXPLICIT_IDS\"}").andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));
        catalog(bearer, actor, "{\"offset\":0,\"limit\":50,\"scope\":\"EXPLICIT_IDS\",\"pictureIds\":[0]}").andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));
    }

    private Long createSpace(String name, User owner) {
        var input = new SpaceAddRequest();
        input.setSpaceName(name);
        input.setSpaceType(1);
        return spaceService.addSpace(input, owner);
    }

    private Picture insertSpacePicture(Long ownerId, Long spaceId, String name) {
        Picture picture = new Picture();
        picture.setUrl("https://example.invalid/" + name + ".png");
        picture.setName("p-" + name);
        picture.setUserId(ownerId);
        picture.setOwnerUserId(ownerId);
        picture.setSpaceId(spaceId);
        picture.setObjectKey("picture/" + name + ".png");
        picture.setPicHash(sha256(name.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        picture.setSourceType("UPLOAD");
        picture.setStorageLocation("MAIN");
        picture.setVisibility("PRIVATE");
        picture.setReviewState("NOT_SUBMITTED");
        pictureMapper.insert(picture);
        return pictureMapper.selectById(picture.getId());
    }

    /** Marks the current resource version as passed under the policy the controllers read. */
    private void moderate(Long pictureId) {
        jdbcTemplate.update("UPDATE core.picture SET moderation_state='PASS',"
                        + " moderated_resource_version=resource_version, moderation_policy_version=?, moderated_at=now()"
                        + " WHERE id=?", contentSafety.getPolicyVersion(), pictureId);
    }

    private org.springframework.test.web.servlet.ResultActions catalog(String bearer, User actor, String body) throws Exception {
        return mockMvc.perform(post("/internal/v1/pictures/catalog")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + bearer)
                .header("X-Internal-Token", "test-internal-token")
                .header("X-Actor-User-Id", actor.getId())
                .content(body));
    }

    private java.util.Set<Long> catalogIds(String bearer, User actor, String body) throws Exception {
        String json = catalog(bearer, actor, body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        var ids = new java.util.TreeSet<Long>();
        new com.fasterxml.jackson.databind.ObjectMapper().readTree(json)
                .path("data").path("records").forEach(record -> ids.add(record.path("id").asLong()));
        return ids;
    }

    @Test
    void disabledAndSoftDeletedMembersCanBeRemovedButOwnerCannot() {
        User owner=register("space_boundary");
        User member=register("removed_member");
        var input=new SpaceAddRequest();input.setSpaceName("boundary");input.setSpaceType(1);
        Long spaceId=spaceService.addSpace(input,owner);
        var identity=org.mockito.Mockito.mock(com.moonbird.picturebackend.service.IdentityService.class);
        when(identity.requireCurrent()).thenReturn(owner);
        var controller=new com.moonbird.picturebackend.controller.SpaceResourceController(identity,authorization,
                spaceService,jdbcTemplate,new org.springframework.transaction.support.TransactionTemplate(transactionManager));
        controller.add(spaceId,new com.moonbird.picturebackend.controller.SpaceResourceController.Member(member.getId(),"VIEWER"));
        jdbcTemplate.update("UPDATE core.app_user SET status='DISABLED' WHERE id=?",member.getId());
        controller.remove(spaceId,member.getId());
        jdbcTemplate.update("UPDATE core.app_user SET status='ACTIVE' WHERE id=?",member.getId());
        assertThatThrownBy(()->authorization.requireSpace(spaceId,member,"VIEW")).isInstanceOf(BusinessException.class);
        controller.add(spaceId,new com.moonbird.picturebackend.controller.SpaceResourceController.Member(member.getId(),"VIEWER"));
        jdbcTemplate.update("UPDATE core.app_user SET deleted_at=CURRENT_TIMESTAMP WHERE id=?",member.getId());
        controller.remove(spaceId,member.getId());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM core.space_user WHERE space_id=? AND user_id=?",Long.class,spaceId,member.getId())).isZero();
        assertThatThrownBy(()->controller.remove(spaceId,owner.getId())).isInstanceOf(BusinessException.class);
    }

    private User register(String prefix) {
        String account = prefix.replace('-', '_') + System.nanoTime();
        Long id = userService.userRegister(account, "c3-password", "c3-password");
        return userService.getById(id);
    }

    private String token(User user) throws Exception {
        String body=mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"account\":\""+user.getUserAccount()+"\",\"password\":\"c3-password\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        return new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).path("data").path("token").asText();
    }

    private void promoteAdmin(User user) {
        user.setUserRole("admin");
        userService.updateById(user);
    }

    private Picture insertPicture(Long ownerId, String visibility, String reviewState, String name) {
        Picture picture = new Picture();
        picture.setUrl("https://example.invalid/" + name + ".png");
        picture.setName("p-" + name);
        picture.setUserId(ownerId);
        picture.setOwnerUserId(ownerId);
        picture.setObjectKey("picture/" + name + ".png");
        picture.setPicHash(sha256(name.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        picture.setSourceType("UPLOAD");
        picture.setStorageLocation("MAIN");
        picture.setVisibility(visibility);
        picture.setReviewState(reviewState);
        pictureMapper.insert(picture);
        return pictureMapper.selectById(picture.getId());
    }

    private int legacyReviewStatus(String reviewState) {
        return switch (reviewState) {
            case "APPROVED" -> PictureReviewStatusEnum.PASS.getValue();
            case "REJECTED" -> PictureReviewStatusEnum.REJECT.getValue();
            default -> PictureReviewStatusEnum.REVIEWING.getValue();
        };
    }

    private int reviewHistoryCount(Long pictureId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM core.picture_review WHERE picture_id = ?", Integer.class, pictureId);
        return count == null ? 0 : count;
    }

    private int favoriteCount(Long userId, Long pictureId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM core.user_picture_favorite WHERE user_id = ? AND picture_id = ?",
                Integer.class, userId, pictureId);
        return count == null ? 0 : count;
    }

    private static String sha256(byte[] bytes) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of().formatHex(digest.digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
