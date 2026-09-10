package com.moonbird.picturebackend.controller;

import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.health.AdminSystemHealthFacade;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.service.IdentityService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class AdminSystemHealthControllerTest {
    @Test void ordinaryUserCannotReadHealth() {
        var identities=mock(IdentityService.class);
        var health=mock(AdminSystemHealthFacade.class);
        var user=new User();user.setRole("USER");
        when(identities.requireCurrent()).thenReturn(user);
        assertThatThrownBy(()->new AdminSystemHealthController(identities,health).health())
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(health);
    }
}
