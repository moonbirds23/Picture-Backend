package com.moonbird.picturebackend.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.moonbird.picturebackend.common.BaseResponse;
import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.manager.CosManager;
import com.moonbird.picturebackend.model.dto.picture.PictureUploadRequest;
import com.moonbird.picturebackend.model.dto.picture.PictureUploadResult;
import com.moonbird.picturebackend.model.entity.Picture;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.model.vo.PictureVO;
import com.moonbird.picturebackend.service.IdentityService;
import com.moonbird.picturebackend.service.PictureService;
import com.moonbird.picturebackend.service.ResourceAuthorizationService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Contract test for the invite-alpha upload response shape (plan §3.1):
 * {@code data = { picture, disposition }} where {@code disposition} is {@code CREATED|EXISTING}.
 *
 * <p>The disposition must come from {@link PictureService.UploadOutcome#created()}: the controller
 * is asserted to call the service exactly once and never to re-derive "is this a duplicate".
 * Non-PASS moderation results must not expose content URLs; BLOCK must fail the request entirely.</p>
 */
class PictureUploadResultTest {

    private final IdentityService identity = mock(IdentityService.class);
    private final ResourceAuthorizationService authorization = mock(ResourceAuthorizationService.class);
    private final PictureService pictures = mock(PictureService.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final CosManager cos = mock(CosManager.class);
    private final PictureResourceController controller = new PictureResourceController(
            identity, authorization, pictures, jdbc, transactions, cos);

    private final User actor = actor();

    /** Mockito returns empty lists for the favorite/review probes, so both actor fields stay safe. */
    private PictureUploadResult upload(long pictureId, boolean created, Long spaceId) {
        when(identity.requireCurrent()).thenReturn(actor);
        when(pictures.uploadPictureOutcome(any(), any(), eq(actor)))
                .thenReturn(new PictureService.UploadOutcome(pictureVO(pictureId), created));
        when(pictures.getById(pictureId)).thenReturn(picture(pictureId, "PASS"));

        BaseResponse<PictureUploadResult> response = controller.upload(
                new MockMultipartFile("file", "示例.png", "image/png", "bytes".getBytes(StandardCharsets.UTF_8)),
                "示例", spaceId, "简介", "风景", List.of("tag-a", "tag-b"));

        assertThat(response.getCode()).isZero();
        assertThat(response.getData()).isNotNull();
        verify(pictures, times(1)).uploadPictureOutcome(any(), any(), eq(actor));
        return response.getData();
    }

    @Test
    void freshUploadReportsCreatedAndEchoesTheStoredRequest() throws Exception {
        PictureUploadResult result = upload(42L, true, null);

        assertThat(result.disposition()).isEqualTo(PictureUploadResult.CREATED);
        assertThat(result.picture().id()).isEqualTo(42L);
        assertThat(result.picture().moderationState()).isEqualTo("PASS");
        assertThat(result.picture().url()).isEqualTo("/api/v1/pictures/42/content");
        assertThat(result.picture().thumbnailUrl()).isEqualTo("/api/v1/pictures/42/thumbnail");

        ArgumentCaptor<PictureUploadRequest> captured = ArgumentCaptor.forClass(PictureUploadRequest.class);
        verify(pictures).uploadPictureOutcome(any(), captured.capture(), any());
        assertThat(captured.getValue().getPicName()).isEqualTo("示例");
        assertThat(captured.getValue().getIntroduction()).isEqualTo("简介");
        assertThat(captured.getValue().getCategory()).isEqualTo("风景");
        assertThat(captured.getValue().getTags()).containsExactly("tag-a", "tag-b");
        assertThat(captured.getValue().getSpaceId()).isNull();

        // Exactly one picture load: the response projection. No duplicate probe, no second read.
        verify(pictures, times(1)).getById(anyLong());

        JsonNode body = new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(result));
        List<String> keys = new ArrayList<>();
        body.fieldNames().forEachRemaining(keys::add);
        assertThat(keys).containsExactlyInAnyOrder("picture", "disposition");
        assertThat(body.path("disposition").asText()).isEqualTo("CREATED");
        assertThat(body.path("picture").path("id").asLong()).isEqualTo(42L);
    }

    @Test
    void dedupeHitReportsExistingAndReturnsTheSurvivingRecord() {
        PictureUploadResult result = upload(9L, false, null);

        assertThat(result.disposition()).isEqualTo(PictureUploadResult.EXISTING);
        assertThat(result.picture().id()).isEqualTo(9L);
        // The verdict is the service outcome, not a second query for duplicates.
        verify(pictures, times(1)).uploadPictureOutcome(any(), any(), any());
        verify(pictures, times(1)).getById(9L);
    }

    @Test
    void quarantineKeepsTheRecordButNeverExposesContentUrls() {
        for (String state : List.of("REVIEW", "ERROR")) {
            when(identity.requireCurrent()).thenReturn(actor);
            when(pictures.uploadPictureOutcome(any(), any(), eq(actor)))
                    .thenReturn(new PictureService.UploadOutcome(pictureVO(7L), true));
            when(pictures.getById(7L)).thenReturn(picture(7L, state));

            PictureUploadResult result = controller.upload(
                    new MockMultipartFile("file", "隔离.png", "image/png", new byte[]{1, 2, 3}),
                    null, null, null, null, null).getData();

            assertThat(result.picture().moderationState()).isEqualTo(state);
            // Quarantined bytes are never addressable from the client.
            assertThat(result.picture().url()).isNull();
            assertThat(result.picture().thumbnailUrl()).isNull();
        }
    }

    @Test
    void blockedContentFailsTheRequestWithoutLoadingAnyResource() {
        when(identity.requireCurrent()).thenReturn(actor);
        when(pictures.uploadPictureOutcome(any(), any(), eq(actor)))
                .thenThrow(new BusinessException(ErrorCode.CONTENT_BLOCKED));

        assertThatThrownBy(() -> controller.upload(
                new MockMultipartFile("file", "违规.png", "image/png", new byte[]{1, 2, 3}),
                null, null, null, null, null))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getCode()).isEqualTo(ErrorCode.CONTENT_BLOCKED.getCode()));

        verify(pictures, never()).getById(anyLong());
    }

    @Test
    void spaceUploadIsAuthorizedBeforeTheBytesAreStored() {
        upload(11L, true, 5L);

        verify(authorization).requireSpace(eq(5L), any(), eq("EDIT"));
        ArgumentCaptor<PictureUploadRequest> captured = ArgumentCaptor.forClass(PictureUploadRequest.class);
        verify(pictures).uploadPictureOutcome(any(), captured.capture(), any());
        assertThat(captured.getValue().getSpaceId()).isEqualTo(5L);
    }

    // ------------------------------------------------------------------

    private static User actor() {
        User user = new User();
        user.setId(7L);
        user.setRole("USER");
        user.setStatus("ACTIVE");
        user.setUserAccount("alpha");
        return user;
    }

    private static PictureVO pictureVO(long id) {
        PictureVO vo = new PictureVO();
        vo.setId(id);
        return vo;
    }

    private static Picture picture(long id, String moderationState) {
        Picture picture = new Picture();
        picture.setId(id);
        picture.setName("示例");
        picture.setOwnerUserId(7L);
        picture.setSourceType("UPLOAD");
        picture.setVisibility("PRIVATE");
        picture.setReviewState("NOT_SUBMITTED");
        picture.setModerationState(moderationState);
        picture.setPicFormat("png");
        picture.setPicSize(1024L);
        picture.setResourceVersion(1L);
        return picture;
    }
}
