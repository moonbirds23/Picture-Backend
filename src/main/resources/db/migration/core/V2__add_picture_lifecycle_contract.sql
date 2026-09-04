ALTER TABLE core.app_user
    ADD COLUMN password_hash VARCHAR(100),
    ADD COLUMN display_name VARCHAR(128),
    ADD COLUMN avatar_object_key TEXT,
    ADD COLUMN profile TEXT,
    ADD COLUMN role VARCHAR(16),
    ADD COLUMN status VARCHAR(16) DEFAULT 'ACTIVE',
    ADD COLUMN created_at TIMESTAMPTZ,
    ADD COLUMN updated_at TIMESTAMPTZ,
    ADD COLUMN deleted_at TIMESTAMPTZ;

UPDATE core.app_user
SET password_hash = user_password,
    display_name = COALESCE(user_name, user_account),
    profile = user_profile,
    role = UPPER(user_role),
    status = 'ACTIVE',
    created_at = create_time,
    updated_at = update_time,
    deleted_at = CASE WHEN is_delete = 1 THEN update_time ELSE NULL END;

ALTER TABLE core.app_user
    ALTER COLUMN status SET DEFAULT 'ACTIVE',
    ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP,
    ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP,
    ALTER COLUMN password_hash SET NOT NULL,
    ALTER COLUMN display_name SET NOT NULL,
    ALTER COLUMN role SET NOT NULL,
    ALTER COLUMN status SET NOT NULL,
    ALTER COLUMN created_at SET NOT NULL,
    ALTER COLUMN updated_at SET NOT NULL,
    ADD CONSTRAINT ck_app_user_role CHECK (role IN ('USER', 'ADMIN')),
    ADD CONSTRAINT ck_app_user_status CHECK (status IN ('ACTIVE', 'DISABLED'));

CREATE UNIQUE INDEX uk_app_user_account_not_deleted
    ON core.app_user (LOWER(user_account))
    WHERE deleted_at IS NULL;

ALTER TABLE core.space
    ADD COLUMN owner_user_id BIGINT,
    ADD COLUMN name VARCHAR(128),
    ADD COLUMN space_kind VARCHAR(16),
    ADD COLUMN max_size_bytes BIGINT,
    ADD COLUMN max_picture_count BIGINT,
    ADD COLUMN total_size_bytes BIGINT,
    ADD COLUMN total_picture_count BIGINT,
    ADD COLUMN created_at TIMESTAMPTZ,
    ADD COLUMN updated_at TIMESTAMPTZ,
    ADD COLUMN deleted_at TIMESTAMPTZ;

UPDATE core.space
SET owner_user_id = user_id,
    name = COALESCE(space_name, '默认空间'),
    space_kind = CASE WHEN space_type = 1 THEN 'TEAM' ELSE 'PERSONAL' END,
    max_size_bytes = COALESCE(max_size, 0),
    max_picture_count = COALESCE(max_count, 0),
    total_size_bytes = COALESCE(total_size, 0),
    total_picture_count = COALESCE(total_count, 0),
    created_at = create_time,
    updated_at = update_time,
    deleted_at = CASE WHEN is_delete = 1 THEN update_time ELSE NULL END;

ALTER TABLE core.space
    ALTER COLUMN total_size_bytes SET DEFAULT 0,
    ALTER COLUMN total_picture_count SET DEFAULT 0,
    ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP,
    ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP,
    ALTER COLUMN owner_user_id SET NOT NULL,
    ALTER COLUMN name SET NOT NULL,
    ALTER COLUMN space_kind SET NOT NULL,
    ALTER COLUMN max_size_bytes SET NOT NULL,
    ALTER COLUMN max_picture_count SET NOT NULL,
    ALTER COLUMN total_size_bytes SET NOT NULL,
    ALTER COLUMN total_picture_count SET NOT NULL,
    ALTER COLUMN created_at SET NOT NULL,
    ALTER COLUMN updated_at SET NOT NULL,
    ADD CONSTRAINT fk_space_owner_user FOREIGN KEY (owner_user_id) REFERENCES core.app_user (id),
    ADD CONSTRAINT ck_space_kind CHECK (space_kind IN ('PERSONAL', 'TEAM'));

ALTER TABLE core.space_user
    ADD COLUMN created_at TIMESTAMPTZ,
    ADD COLUMN updated_at TIMESTAMPTZ;

UPDATE core.space_user
SET created_at = create_time,
    updated_at = update_time;

ALTER TABLE core.space_user
    ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP,
    ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP,
    ALTER COLUMN created_at SET NOT NULL,
    ALTER COLUMN updated_at SET NOT NULL;

ALTER INDEX core.idx_picture_review_status RENAME TO idx_picture_legacy_review_status;
ALTER TABLE core.picture RENAME COLUMN review_status TO legacy_review_status;
ALTER TABLE core.picture ALTER COLUMN tags TYPE JSONB
    USING CASE
        WHEN tags IS NULL OR BTRIM(tags) = '' THEN '[]'::JSONB
        ELSE tags::JSONB
    END;
ALTER TABLE core.picture ALTER COLUMN tags SET DEFAULT '[]'::JSONB;

ALTER TABLE core.picture
    ADD COLUMN owner_user_id BIGINT,
    ADD COLUMN object_key TEXT,
    ADD COLUMN thumbnail_object_key TEXT,
    ADD COLUMN pic_hash VARCHAR(64),
    ADD COLUMN source_type VARCHAR(32),
    ADD COLUMN storage_location VARCHAR(16),
    ADD COLUMN visibility VARCHAR(16),
    ADD COLUMN review_status VARCHAR(16),
    ADD COLUMN created_at TIMESTAMPTZ,
    ADD COLUMN updated_at TIMESTAMPTZ,
    ADD COLUMN deleted_at TIMESTAMPTZ;

UPDATE core.picture
SET owner_user_id = user_id,
    object_key = url,
    thumbnail_object_key = thumbnail_url,
    pic_hash = MD5(CONCAT(id, ':', url)) || MD5(CONCAT(url, ':', id)),
    source_type = 'URL_IMPORT',
    storage_location = 'MAIN',
    visibility = CASE WHEN legacy_review_status = 1 THEN 'PUBLIC' ELSE 'PRIVATE' END,
    review_status = CASE legacy_review_status
        WHEN 1 THEN 'APPROVED'
        WHEN 2 THEN 'REJECTED'
        ELSE 'PENDING'
    END,
    created_at = create_time,
    updated_at = update_time,
    deleted_at = CASE WHEN is_delete = 1 THEN update_time ELSE NULL END;

ALTER TABLE core.picture
    ALTER COLUMN source_type SET DEFAULT 'UPLOAD',
    ALTER COLUMN storage_location SET DEFAULT 'MAIN',
    ALTER COLUMN visibility SET DEFAULT 'PRIVATE',
    ALTER COLUMN review_status SET DEFAULT 'NOT_SUBMITTED',
    ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP,
    ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP,
    ALTER COLUMN owner_user_id SET NOT NULL,
    ALTER COLUMN object_key SET NOT NULL,
    ALTER COLUMN pic_hash SET NOT NULL,
    ALTER COLUMN source_type SET NOT NULL,
    ALTER COLUMN storage_location SET NOT NULL,
    ALTER COLUMN visibility SET NOT NULL,
    ALTER COLUMN review_status SET NOT NULL,
    ALTER COLUMN created_at SET NOT NULL,
    ALTER COLUMN updated_at SET NOT NULL,
    ADD CONSTRAINT fk_picture_owner_user FOREIGN KEY (owner_user_id) REFERENCES core.app_user (id),
    ADD CONSTRAINT ck_picture_source_type CHECK (source_type IN ('UPLOAD', 'URL_IMPORT', 'AI_GENERATED')),
    ADD CONSTRAINT ck_picture_storage_location CHECK (storage_location IN ('MAIN', 'CACHE')),
    ADD CONSTRAINT ck_picture_visibility CHECK (visibility IN ('PRIVATE', 'PUBLIC')),
    ADD CONSTRAINT ck_picture_review_state CHECK (review_status IN ('NOT_SUBMITTED', 'PENDING', 'APPROVED', 'REJECTED'));

CREATE UNIQUE INDEX uk_picture_owner_hash_active
    ON core.picture (owner_user_id, pic_hash)
    WHERE deleted_at IS NULL AND is_delete = 0;
CREATE INDEX idx_picture_public_gallery
    ON core.picture (created_at DESC, id DESC)
    WHERE visibility = 'PUBLIC' AND review_status = 'APPROVED' AND deleted_at IS NULL AND is_delete = 0;
CREATE INDEX idx_picture_owner_created
    ON core.picture (owner_user_id, created_at DESC, id DESC)
    WHERE deleted_at IS NULL AND is_delete = 0;

CREATE TABLE core.picture_review
(
    id               BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    picture_id       BIGINT NOT NULL,
    reviewer_user_id BIGINT NOT NULL,
    decision         VARCHAR(16) NOT NULL,
    message          TEXT,
    created_at       TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT fk_picture_review_picture FOREIGN KEY (picture_id) REFERENCES core.picture (id),
    CONSTRAINT fk_picture_review_user FOREIGN KEY (reviewer_user_id) REFERENCES core.app_user (id),
    CONSTRAINT ck_picture_review_decision CHECK (decision IN ('APPROVED', 'REJECTED'))
);

CREATE INDEX idx_picture_review_picture_created
    ON core.picture_review (picture_id, created_at DESC, id DESC);

CREATE TABLE core.user_picture_favorite
(
    user_id    BIGINT NOT NULL,
    picture_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP NOT NULL,
    PRIMARY KEY (user_id, picture_id),
    CONSTRAINT fk_favorite_user FOREIGN KEY (user_id) REFERENCES core.app_user (id),
    CONSTRAINT fk_favorite_picture FOREIGN KEY (picture_id) REFERENCES core.picture (id)
);

CREATE INDEX idx_favorite_picture ON core.user_picture_favorite (picture_id);

CREATE TABLE core.internal_idempotency
(
    idempotency_key VARCHAR(128) PRIMARY KEY,
    operation       VARCHAR(64) NOT NULL,
    actor_user_id   BIGINT NOT NULL,
    resource_id     BIGINT,
    request_hash    VARCHAR(64) NOT NULL,
    status          VARCHAR(16) NOT NULL,
    created_at      TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP NOT NULL,
    expires_at      TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_idempotency_actor FOREIGN KEY (actor_user_id) REFERENCES core.app_user (id),
    CONSTRAINT ck_idempotency_status CHECK (status IN ('PROCESSING', 'SUCCEEDED', 'FAILED'))
);

CREATE INDEX idx_idempotency_expires_at ON core.internal_idempotency (expires_at);

-- Temporary expand-and-contract bridge. The legacy columns remain writable during
-- Stage C; Stage D will switch every caller to the contract columns and remove
-- these synchronization triggers together with the legacy columns.
CREATE OR REPLACE FUNCTION core.sync_app_user_contract_columns()
RETURNS TRIGGER AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF NEW.user_password IS DISTINCT FROM OLD.user_password
            AND NEW.password_hash IS NOT DISTINCT FROM OLD.password_hash THEN
            NEW.password_hash := NEW.user_password;
        END IF;
        IF NEW.user_name IS DISTINCT FROM OLD.user_name
            AND NEW.display_name IS NOT DISTINCT FROM OLD.display_name THEN
            NEW.display_name := COALESCE(NEW.user_name, NEW.user_account);
        END IF;
        IF NEW.user_profile IS DISTINCT FROM OLD.user_profile
            AND NEW.profile IS NOT DISTINCT FROM OLD.profile THEN
            NEW.profile := NEW.user_profile;
        END IF;
        IF NEW.user_role IS DISTINCT FROM OLD.user_role
            AND NEW.role IS NOT DISTINCT FROM OLD.role THEN
            NEW.role := UPPER(NEW.user_role);
        END IF;
        IF NEW.is_delete IS DISTINCT FROM OLD.is_delete AND NEW.is_delete = 1 THEN
            NEW.deleted_at := COALESCE(NEW.deleted_at, CURRENT_TIMESTAMP);
        END IF;
        IF NEW.updated_at IS NOT DISTINCT FROM OLD.updated_at THEN
            NEW.updated_at := CURRENT_TIMESTAMP;
        END IF;
    END IF;
    NEW.password_hash := COALESCE(NEW.password_hash, NEW.user_password);
    NEW.display_name := COALESCE(NEW.display_name, NEW.user_name, NEW.user_account);
    NEW.profile := COALESCE(NEW.profile, NEW.user_profile);
    NEW.role := COALESCE(NEW.role, UPPER(NEW.user_role), 'USER');
    NEW.status := COALESCE(NEW.status, 'ACTIVE');
    NEW.created_at := COALESCE(NEW.created_at, NEW.create_time, CURRENT_TIMESTAMP);
    NEW.updated_at := COALESCE(NEW.updated_at, NEW.update_time, CURRENT_TIMESTAMP);
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_app_user_contract_columns
BEFORE INSERT OR UPDATE ON core.app_user
FOR EACH ROW EXECUTE FUNCTION core.sync_app_user_contract_columns();

CREATE OR REPLACE FUNCTION core.sync_space_contract_columns()
RETURNS TRIGGER AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF NEW.space_name IS DISTINCT FROM OLD.space_name
            AND NEW.name IS NOT DISTINCT FROM OLD.name THEN
            NEW.name := COALESCE(NEW.space_name, '默认空间');
        END IF;
        IF NEW.is_delete IS DISTINCT FROM OLD.is_delete AND NEW.is_delete = 1 THEN
            NEW.deleted_at := COALESCE(NEW.deleted_at, CURRENT_TIMESTAMP);
        END IF;
        IF NEW.updated_at IS NOT DISTINCT FROM OLD.updated_at THEN
            NEW.updated_at := CURRENT_TIMESTAMP;
        END IF;
    END IF;
    NEW.owner_user_id := COALESCE(NEW.owner_user_id, NEW.user_id);
    NEW.name := COALESCE(NEW.name, NEW.space_name, '默认空间');
    NEW.space_kind := COALESCE(NEW.space_kind, CASE WHEN NEW.space_type = 1 THEN 'TEAM' ELSE 'PERSONAL' END);
    NEW.max_size_bytes := COALESCE(NEW.max_size_bytes, NEW.max_size, 0);
    NEW.max_picture_count := COALESCE(NEW.max_picture_count, NEW.max_count, 0);
    NEW.total_size_bytes := COALESCE(NEW.total_size_bytes, NEW.total_size, 0);
    NEW.total_picture_count := COALESCE(NEW.total_picture_count, NEW.total_count, 0);
    NEW.created_at := COALESCE(NEW.created_at, NEW.create_time, CURRENT_TIMESTAMP);
    NEW.updated_at := COALESCE(NEW.updated_at, NEW.update_time, CURRENT_TIMESTAMP);
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_space_contract_columns
BEFORE INSERT OR UPDATE ON core.space
FOR EACH ROW EXECUTE FUNCTION core.sync_space_contract_columns();

CREATE OR REPLACE FUNCTION core.sync_space_user_contract_columns()
RETURNS TRIGGER AS $$
BEGIN
    NEW.created_at := COALESCE(NEW.created_at, NEW.create_time, CURRENT_TIMESTAMP);
    NEW.updated_at := CASE
        WHEN TG_OP = 'UPDATE' AND NEW.updated_at IS NOT DISTINCT FROM OLD.updated_at THEN CURRENT_TIMESTAMP
        ELSE COALESCE(NEW.updated_at, NEW.update_time, CURRENT_TIMESTAMP)
    END;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_space_user_contract_columns
BEFORE INSERT OR UPDATE ON core.space_user
FOR EACH ROW EXECUTE FUNCTION core.sync_space_user_contract_columns();

CREATE OR REPLACE FUNCTION core.sync_picture_contract_columns()
RETURNS TRIGGER AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF NEW.is_delete IS DISTINCT FROM OLD.is_delete AND NEW.is_delete = 1 THEN
            NEW.deleted_at := COALESCE(NEW.deleted_at, CURRENT_TIMESTAMP);
        END IF;
        IF NEW.updated_at IS NOT DISTINCT FROM OLD.updated_at THEN
            NEW.updated_at := CURRENT_TIMESTAMP;
        END IF;
    END IF;
    NEW.owner_user_id := COALESCE(NEW.owner_user_id, NEW.user_id);
    NEW.object_key := COALESCE(NEW.object_key, NEW.url);
    NEW.thumbnail_object_key := COALESCE(NEW.thumbnail_object_key, NEW.thumbnail_url);
    NEW.pic_hash := COALESCE(
        NEW.pic_hash,
        MD5(CONCAT(NEW.id, ':', NEW.url)) || MD5(CONCAT(NEW.url, ':', NEW.id))
    );
    NEW.source_type := COALESCE(NEW.source_type, 'UPLOAD');
    NEW.storage_location := COALESCE(NEW.storage_location, 'MAIN');
    NEW.visibility := COALESCE(NEW.visibility, 'PRIVATE');
    NEW.review_status := COALESCE(NEW.review_status, 'NOT_SUBMITTED');
    NEW.created_at := COALESCE(NEW.created_at, NEW.create_time, CURRENT_TIMESTAMP);
    NEW.updated_at := COALESCE(NEW.updated_at, NEW.update_time, CURRENT_TIMESTAMP);
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_picture_contract_columns
BEFORE INSERT OR UPDATE ON core.picture
FOR EACH ROW EXECUTE FUNCTION core.sync_picture_contract_columns();
