-- Photo posts. Ids are TSIDs, so "newest first" is ORDER BY id DESC and (author_id, id) serves
-- the profile grid. A status column (PROCESSING/PUBLISHED/FAILED) arrives with the media pipeline.
CREATE TABLE posts (
    id         bigint      PRIMARY KEY,
    author_id  bigint      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    caption    text        NOT NULL DEFAULT '',
    created_at timestamptz NOT NULL
);

CREATE INDEX ix_posts_author_id ON posts (author_id, id DESC);

-- The carousel: media in display order. A media item belongs to at most one post.
CREATE TABLE post_media (
    post_id  bigint   NOT NULL REFERENCES posts (id) ON DELETE CASCADE,
    media_id bigint   NOT NULL REFERENCES media (id),
    position smallint NOT NULL,
    CONSTRAINT pk_post_media PRIMARY KEY (post_id, position),
    CONSTRAINT uq_post_media_media UNIQUE (media_id),
    CONSTRAINT ck_post_media_position CHECK (position BETWEEN 0 AND 9)
);
