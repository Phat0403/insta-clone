-- Uploaded images. Bytes live in object storage under object_key; this row tracks ownership and
-- the lifecycle PENDING -> UPLOADED, plus whether something (a post or an avatar) uses it.
CREATE TABLE media (
    id            bigint       PRIMARY KEY,
    owner_id      bigint       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    status        varchar(16)  NOT NULL,
    content_type  varchar(32)  NOT NULL,
    declared_size bigint       NOT NULL,
    size_bytes    bigint,
    object_key    varchar(64)  NOT NULL,
    created_at    timestamptz  NOT NULL,
    uploaded_at   timestamptz,
    attached_at   timestamptz,
    detached_at   timestamptz,
    CONSTRAINT uq_media_object_key UNIQUE (object_key),
    CONSTRAINT ck_media_status CHECK (status IN ('PENDING', 'UPLOADED')),
    CONSTRAINT ck_media_attached_only_when_uploaded CHECK (attached_at IS NULL OR status = 'UPLOADED')
);

CREATE INDEX ix_media_owner ON media (owner_id);
-- Hourly cleanup scans only unattached media, oldest first.
CREATE INDEX ix_media_unattached ON media (coalesce(detached_at, created_at)) WHERE attached_at IS NULL;

ALTER TABLE users
    ADD COLUMN avatar_media_id bigint REFERENCES media (id) ON DELETE SET NULL;
