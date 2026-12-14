-- Media processing (expand only: every new column is nullable or has a default, so the previous
-- application version keeps working). Existing posts are already visible, so the default status
-- is PUBLISHED; new posts are inserted as PROCESSING explicitly. Adding a column with a constant
-- default does not rewrite the table.
ALTER TABLE posts
    ADD COLUMN status         varchar(16) NOT NULL DEFAULT 'PUBLISHED',
    ADD COLUMN failure_reason text,
    ADD COLUMN published_at   timestamptz,
    ADD CONSTRAINT ck_posts_status CHECK (status IN ('PROCESSING', 'PUBLISHED', 'FAILED'));

-- original_bucket: where object_key lives. 'public' (avatars, images from before processing, the
-- synthetic pool) or 'uploads' (private; new post images). Outputs live in the public bucket under
-- m/<content_sha256>/v<version>/, described by variants:
-- [{"name": "master", "width": 1440, "height": 1080, "key": "m/.../master.webp"}, ...].
ALTER TABLE media
    ADD COLUMN original_bucket  varchar(16) NOT NULL DEFAULT 'public',
    ADD COLUMN processing_state varchar(16) NOT NULL DEFAULT 'UNPROCESSED',
    ADD COLUMN rejection_reason text,
    ADD COLUMN content_sha256   bytea,
    ADD COLUMN width            integer,
    ADD COLUMN height           integer,
    ADD COLUMN blurhash         text,
    ADD COLUMN variants         jsonb,
    ADD CONSTRAINT ck_media_original_bucket CHECK (original_bucket IN ('public', 'uploads')),
    ADD CONSTRAINT ck_media_processing_state CHECK (processing_state IN ('UNPROCESSED', 'PROCESSED', 'REJECTED'));

-- Outputs are shared by every media row with the same content: deleted only when none is left.
CREATE INDEX ix_media_content_sha256 ON media (content_sha256) WHERE content_sha256 IS NOT NULL;
-- Shared originals (the synthetic pool) are processed once: later rows copy the first result.
CREATE INDEX ix_media_processed_key ON media (object_key) WHERE processing_state = 'PROCESSED';
