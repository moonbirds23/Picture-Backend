-- Stage 3: High-cardinality query optimization indexes and PostgreSQL extended statistics.

-- 1. Covering partial index for public gallery default feed & keyset/deferred-join deep pagination.
--    Leading moderation_policy_version avoids heap recheck on policy filter and enables Index Only Scan.
CREATE INDEX IF NOT EXISTS idx_picture_public_policy_feed
    ON core.picture (moderation_policy_version, created_at DESC, id DESC)
    WHERE visibility = 'PUBLIC'
      AND review_status = 'APPROVED'
      AND moderation_state = 'PASS'
      AND moderated_resource_version = resource_version
      AND deleted_at IS NULL;

-- 2. Covering partial index for public gallery category feed (zero-sort Index Scan on category + created_at DESC).
CREATE INDEX IF NOT EXISTS idx_picture_public_category_feed
    ON core.picture (moderation_policy_version, category, created_at DESC, id DESC)
    WHERE visibility = 'PUBLIC'
      AND review_status = 'APPROVED'
      AND moderation_state = 'PASS'
      AND moderated_resource_version = resource_version
      AND deleted_at IS NULL;

-- 3. GIN index with jsonb_path_ops for fast @> tag containment queries.
CREATE INDEX IF NOT EXISTS idx_picture_tags_gin
    ON core.picture USING GIN (tags jsonb_path_ops)
    WHERE deleted_at IS NULL;

-- 4. Trigram GIN index for ILIKE '%keyword%' fuzzy search when pg_trgm extension is installed.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'pg_trgm') THEN
        BEGIN
            CREATE EXTENSION IF NOT EXISTS pg_trgm WITH SCHEMA public;
        EXCEPTION WHEN insufficient_privilege THEN
            RAISE NOTICE 'Skipping pg_trgm extension creation under non-superuser role';
        END;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'pg_trgm') THEN
        EXECUTE 'CREATE INDEX IF NOT EXISTS idx_picture_name_trgm ON core.picture USING GIN (name public.gin_trgm_ops) WHERE deleted_at IS NULL';
    END IF;
END $$;

-- 5. Extended multi-column statistics so PostgreSQL planner accurately estimates correlated
--    public-gallery predicates instead of underestimating cardinality by orders of magnitude.
CREATE STATISTICS IF NOT EXISTS core.st_picture_public_corr (dependencies, mcv)
    ON visibility, review_status, moderation_state, moderation_policy_version, category
    FROM core.picture;
