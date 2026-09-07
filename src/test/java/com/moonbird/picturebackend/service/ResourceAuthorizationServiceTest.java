package com.moonbird.picturebackend.service;

import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.mapper.PictureMapper;
import com.moonbird.picturebackend.mapper.SpaceMapper;
import com.moonbird.picturebackend.model.entity.Picture;
import com.moonbird.picturebackend.model.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ResourceAuthorizationServiceTest {
    private final PictureMapper pictures = mock(PictureMapper.class);
    private final ResourceAuthorizationService authorization = new ResourceAuthorizationService(
            pictures, mock(SpaceMapper.class), mock(JdbcTemplate.class));

    @Test
    void platformAdminCanPreviewPendingPictureForModeration() {
        Picture picture = pendingPicture();
        when(pictures.selectById(10L)).thenReturn(picture);
        User admin = new User();
        admin.setId(99L);
        admin.setRole("ADMIN");

        assertThat(authorization.requirePicture(10L, admin, "VIEW")).isSameAs(picture);
    }

    @Test
    void ordinaryNonOwnerCannotPreviewPendingPicture() {
        Picture picture = pendingPicture();
        when(pictures.selectById(10L)).thenReturn(picture);
        User user = new User();
        user.setId(98L);
        user.setRole("USER");

        assertThatThrownBy(() -> authorization.requirePicture(10L, user, "VIEW"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void platformAdminCannotReadUnsubmittedPrivatePicture() {
        Picture picture = pendingPicture();
        picture.setVisibility("PRIVATE");
        picture.setReviewState("NOT_SUBMITTED");
        when(pictures.selectById(10L)).thenReturn(picture);
        User admin = new User();
        admin.setId(99L);
        admin.setRole("ADMIN");

        assertThatThrownBy(() -> authorization.requirePicture(10L, admin, "VIEW"))
                .isInstanceOf(BusinessException.class);
    }

    private Picture pendingPicture() {
        Picture picture = new Picture();
        picture.setId(10L);
        picture.setOwnerUserId(1L);
        picture.setVisibility("PUBLIC");
        picture.setReviewState("PENDING");
        return picture;
    }
}
