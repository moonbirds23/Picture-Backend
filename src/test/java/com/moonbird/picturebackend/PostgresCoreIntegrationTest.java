package com.moonbird.picturebackend;

import cn.dev33.satoken.dao.SaTokenDao;
import cn.dev33.satoken.dao.SaTokenDaoDefaultImpl;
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
import com.moonbird.picturebackend.service.SpaceAnalyzeService;
import com.moonbird.picturebackend.service.PictureService;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.annotation.Transactional;

import jakarta.annotation.Resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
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
    private SpaceUserMapper spaceUserMapper;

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
            mockMvc.perform(post("/user/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"userAccount":"%s","userPassword":"stage-b-password"}
                                    """.formatted(account)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.userAccount").value(account));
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
        picture.setUrl("https://example.invalid/stage-b.png");
        picture.setName("stage-b-picture");
        picture.setCategory("integration");
        picture.setTags("[\"stage-c\"]");
        picture.setPicSize(128L);
        picture.setUserId(userId);
        picture.setSpaceId(space.getId());
        picture.setReviewStatus(0);
        assertThat(pictureMapper.insert(picture)).isEqualTo(1);
        Picture persistedPicture = pictureMapper.selectById(picture.getId());
        assertThat(persistedPicture.getSpaceId()).isEqualTo(space.getId());
        assertThat(persistedPicture.getOwnerUserId()).isEqualTo(userId);
        assertThat(persistedPicture.getObjectKey()).isEqualTo(picture.getUrl());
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
        when(filePictureUpload.uploadPicture(org.mockito.ArgumentMatchers.any(), anyString()))
                .thenReturn(upload);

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
}
