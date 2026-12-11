-- Stage 1: Space quota optimistic version, DB-level hard bounds, and duplicate index cleanup.
ALTER TABLE core.space
    ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;

-- Repair any pre-existing out-of-bounds derived counts defensively before adding CHECK constraints.
UPDATE core.space
SET total_size_bytes = GREATEST(0, LEAST(total_size_bytes, max_size_bytes)),
    total_picture_count = GREATEST(0, LEAST(total_picture_count, max_picture_count))
WHERE total_size_bytes < 0
   OR total_picture_count < 0
   OR total_size_bytes > max_size_bytes
   OR total_picture_count > max_picture_count;

ALTER TABLE core.space
    DROP CONSTRAINT IF EXISTS ck_space_quota_non_negative,
    DROP CONSTRAINT IF EXISTS ck_space_quota_within_limit;

ALTER TABLE core.space
    ADD CONSTRAINT ck_space_quota_non_negative
        CHECK (total_size_bytes >= 0 AND total_picture_count >= 0),
    ADD CONSTRAINT ck_space_quota_within_limit
        CHECK (total_size_bytes <= max_size_bytes AND total_picture_count <= max_picture_count);

-- V2 created uk_app_user_account_not_deleted and V4 created identical uk_app_user_account_active.
DROP INDEX IF EXISTS core.uk_app_user_account_not_deleted;
