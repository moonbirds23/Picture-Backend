CREATE TABLE core.picture_provenance
(
    picture_id             BIGINT PRIMARY KEY,
    provider               VARCHAR(64),
    provider_asset_id      VARCHAR(256),
    model                  VARCHAR(128),
    provider_request_id    VARCHAR(128),
    conversation_id        UUID,
    turn_id                UUID,
    prompt_sha256          CHAR(64),
    ai_generated           BOOLEAN NOT NULL,
    metadata               JSONB NOT NULL DEFAULT '{}'::JSONB,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_picture_provenance_picture
        FOREIGN KEY (picture_id) REFERENCES core.picture (id),
    CONSTRAINT ck_picture_provenance_prompt_sha256
        CHECK (prompt_sha256 IS NULL OR prompt_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_picture_provenance_metadata_object
        CHECK (jsonb_typeof(metadata) = 'object'),
    CONSTRAINT ck_picture_provenance_metadata_keys
        CHECK ((metadata - ARRAY['finishReason', 'size', 'quality', 'style']::TEXT[]) = '{}'::JSONB)
);

CREATE INDEX idx_picture_provenance_provider_asset
    ON core.picture_provenance (provider, provider_asset_id)
    WHERE provider IS NOT NULL AND provider_asset_id IS NOT NULL;
CREATE INDEX idx_picture_provenance_conversation_turn
    ON core.picture_provenance (conversation_id, turn_id)
    WHERE conversation_id IS NOT NULL;

CREATE OR REPLACE FUNCTION core.reject_immutable_provenance_change()
RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'picture_provenance is immutable';
END $$;

CREATE TRIGGER picture_provenance_immutable
BEFORE UPDATE OR DELETE ON core.picture_provenance
FOR EACH ROW EXECUTE FUNCTION core.reject_immutable_provenance_change();

