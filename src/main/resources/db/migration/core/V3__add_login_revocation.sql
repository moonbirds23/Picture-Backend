-- Additive security migration. Legacy column contraction follows after caller migration.
ALTER TABLE core.app_user ADD COLUMN auth_version BIGINT NOT NULL DEFAULT 0;
CREATE TABLE core.user_security_audit (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_user_id BIGINT NOT NULL REFERENCES core.app_user(id),
    target_user_id BIGINT NOT NULL REFERENCES core.app_user(id),
    action VARCHAR(32) NOT NULL,
    old_value VARCHAR(32),
    new_value VARCHAR(32),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

