package com.moonbird.picturebackend.moderation;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class StageGModerationMigrationContractTest {
    @Test
    void v8MakesFactsAppendOnlyAndInvalidatesSnapshotsOnResourceChanges() throws Exception {
        String sql = Files.readString(Path.of("src/main/resources/db/migration/core/V8__content_moderation.sql"));
        assertThat(sql).contains("content_moderation_immutable", "BEFORE UPDATE OR DELETE",
                "moderation_state := 'NOT_CHECKED'", "moderated_resource_version = resource_version",
                "AI_PROMPT", "GALLERY_UPLOAD", "CONTROLLED_IMPORT", "GENERATED_IMAGE", "PUBLICATION");
    }

    @Test
    void v9DoesNotInventLegacyProvenanceAndRestrictsMetadataKeys() throws Exception {
        String sql = Files.readString(Path.of("src/main/resources/db/migration/core/V9__picture_provenance.sql"));
        assertThat(sql).contains("picture_id", "PRIMARY KEY", "picture_provenance_immutable",
                "finishReason", "quality").doesNotContain("INSERT INTO core.picture_provenance");
    }
}
