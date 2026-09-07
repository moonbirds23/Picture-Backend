package com.moonbird.picturebackend.config;

import com.moonbird.picturebackend.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class BootstrapAdminInitializerTest {
    private static final String EXAMPLE_PASSWORD = "Example!bootstrap-42";
    private final UserService users = mock(UserService.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    @Test
    void createsAndPromotesAdminOnlyWhenAccountDoesNotExist() {
        when(jdbc.queryForList(anyString(), eq("platform_admin"))).thenReturn(List.of());
        when(users.userRegister("platform_admin", EXAMPLE_PASSWORD, EXAMPLE_PASSWORD)).thenReturn(42L);
        when(jdbc.update(anyString(), eq("Platform Administrator"), eq(42L))).thenReturn(1);

        new BootstrapAdminInitializer(users, jdbc, "Platform_Admin", EXAMPLE_PASSWORD).run(null);

        verify(users).userRegister("platform_admin", EXAMPLE_PASSWORD, EXAMPLE_PASSWORD);
        verify(jdbc).update(anyString(), eq("Platform Administrator"), eq(42L));
    }

    @Test
    void keepsAnExistingActiveAdministratorWithoutResettingPassword() {
        when(jdbc.queryForList(anyString(), eq("platform_admin")))
                .thenReturn(List.of(Map.of("id", 42L, "role", "ADMIN", "status", "ACTIVE")));

        new BootstrapAdminInitializer(users, jdbc, "platform_admin", EXAMPLE_PASSWORD).run(null);

        verifyNoInteractions(users);
        verify(jdbc, never()).update(anyString(), any(), any());
    }

    @Test
    void refusesToPromoteAnExistingOrdinaryUser() {
        when(jdbc.queryForList(anyString(), eq("platform_admin")))
                .thenReturn(List.of(Map.of("id", 42L, "role", "USER", "status", "ACTIVE")));

        assertThatThrownBy(() -> new BootstrapAdminInitializer(users, jdbc, "platform_admin", EXAMPLE_PASSWORD).run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("different role or status");
        verifyNoInteractions(users);
    }
}
