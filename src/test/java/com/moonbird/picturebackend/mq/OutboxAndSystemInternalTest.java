package com.moonbird.picturebackend.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.moonbird.picturebackend.config.InternalServiceProperties;
import com.moonbird.picturebackend.config.InternalTokenValidator;
import com.moonbird.picturebackend.controller.InternalSystemPictureController;
import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.manager.CosManager;
import com.moonbird.picturebackend.model.entity.Picture;
import com.moonbird.picturebackend.service.PictureService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OutboxAndSystemInternalTest {

    @Test
    void outboxRecordEventSerializesPayloadWithoutSecretsOrTokens() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        PictureOutboxService service = new PictureOutboxService(jdbc, mapper);

        Picture pic = new Picture();
        pic.setId(101L);
        pic.setOwnerUserId(7L);
        pic.setSpaceId(9L);
        pic.setVisibility("PRIVATE");
        pic.setReviewState("NOT_SUBMITTED");
        pic.setModerationState("PASS");
        pic.setResourceVersion(3L);

        UUID eventId = service.recordEvent(PictureEventConstants.ROUTING_UPLOADED, pic, List.of("space/9/a.png"));
        assertThat(eventId).isNotNull();

        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(contains("INSERT INTO core.outbox_event"),
                eq(eventId), eq(PictureEventConstants.ROUTING_UPLOADED), eq(101L), eq(3L),
                jsonCaptor.capture(), any());
        String json = jsonCaptor.getValue();
        assertThat(json).contains("\"pictureId\":101").contains("\"sourceVersion\":3");
        assertThat(json).doesNotContain("Bearer").doesNotContain("Authorization");
    }

    @Test
    void systemInternalControllerEnforcesPrincipalModerationAndVersionChecks() {
        InternalServiceProperties props = new InternalServiceProperties();
        props.setToken("super-secret-internal-token");
        InternalTokenValidator validator = new InternalTokenValidator();
        org.springframework.test.util.ReflectionTestUtils.setField(validator, "properties", props);
        PictureService pictures = mock(PictureService.class);
        CosManager cos = mock(CosManager.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        InternalSystemPictureController controller =
                new InternalSystemPictureController(validator, pictures, cos, jdbc);

        MockHttpServletRequest badPrincipal = new MockHttpServletRequest();
        badPrincipal.addHeader("X-Internal-Token", "super-secret-internal-token");
        badPrincipal.addHeader("X-System-Principal", "unknown");
        assertThatThrownBy(() -> controller.metadata(10L, badPrincipal))
                .isInstanceOfSatisfying(BusinessException.class,
                        err -> assertThat(err.getCode()).isEqualTo(ErrorCode.FORBIDDEN_ERROR.getCode()));

        Picture unmoderated = new Picture();
        unmoderated.setId(10L);
        unmoderated.setResourceVersion(2L);
        unmoderated.setModerationState("REVIEW");
        unmoderated.setModeratedResourceVersion(2L);
        when(pictures.getById(10L)).thenReturn(unmoderated);

        MockHttpServletRequest validReq = new MockHttpServletRequest();
        validReq.addHeader("X-Internal-Token", "super-secret-internal-token");
        validReq.addHeader("X-System-Principal", PictureEventConstants.SYSTEM_PRINCIPAL_AI_INDEXER);

        assertThatThrownBy(() -> controller.content(10L, validReq, new MockHttpServletResponse()))
                .isInstanceOfSatisfying(BusinessException.class,
                        err -> assertThat(err.getCode()).isEqualTo(ErrorCode.FORBIDDEN_ERROR.getCode()));
        verifyNoInteractions(cos);

        assertThatThrownBy(() -> controller.reportProfileStatus(
                10L, new InternalSystemPictureController.ProfileStatusRequest(1L, "READY", "READY"), validReq))
                .isInstanceOfSatisfying(BusinessException.class,
                        err -> assertThat(err.getCode()).isEqualTo(ErrorCode.CONFLICT_ERROR.getCode()));
    }
}
