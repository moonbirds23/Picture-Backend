package com.moonbird.picturebackend.moderation;

import com.moonbird.picturebackend.config.ContentSafetyProperties;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ContentModerationServiceImplTest {
    @Test
    void disabledSafetyFailsClosedWithoutCallingAProvider() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(org.springframework.jdbc.core.RowMapper.class), any(Object[].class)))
                .thenReturn(List.of());
        ContentSafetyProperties properties = new ContentSafetyProperties();
        properties.setEnabled(false);
        ModerationProvider provider = mock(ModerationProvider.class);
        var service = new ContentModerationServiceImpl(List.of(provider), properties, jdbc);

        var result = service.assess(ModerationRequest.text(7, "turn-1",
                "a".repeat(64), "hello"));

        assertThat(result.result().decision()).isEqualTo(ModerationDecision.ERROR);
        assertThat(result.result().errorCategory()).isEqualTo(ModerationErrorCategory.CONFIGURATION);
        verifyNoInteractions(provider);
    }
}
