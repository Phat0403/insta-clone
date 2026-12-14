-- Flat comments, newest first by TSID. The 500-character rule is checked in code after trimming;
-- the CHECK is a safety net (char_length counts characters, not bytes).
ALTER TABLE posts ADD COLUMN comment_count bigint NOT NULL DEFAULT 0;

CREATE TABLE comments (
    id         bigint      PRIMARY KEY,
    post_id    bigint      NOT NULL REFERENCES posts (id) ON DELETE CASCADE,
    author_id  bigint      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    text       text        NOT NULL,
    created_at timestamptz NOT NULL,
    CONSTRAINT ck_comments_text CHECK (char_length(text) BETWEEN 1 AND 500)
);

CREATE INDEX ix_comments_post_id ON comments (post_id, id DESC);
