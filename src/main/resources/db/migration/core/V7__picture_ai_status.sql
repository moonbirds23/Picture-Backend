CREATE TABLE core.picture_ai_status (
    picture_id bigint PRIMARY KEY REFERENCES core.picture(id) ON DELETE CASCADE,
    source_version bigint NOT NULL,
    profile_status varchar(16) NOT NULL,
    vector_status varchar(16) NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ck_picture_ai_profile_status CHECK(profile_status IN ('READY','FAILED')),
    CONSTRAINT ck_picture_ai_vector_status CHECK(vector_status IN ('PENDING','READY','FAILED'))
);
