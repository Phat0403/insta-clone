-- Likes. The counter lives on the post row and changes in the same transaction as the like row
-- (exact, but every like of one post takes that row's lock: the Tier 1 baseline that
-- add-buffered-like-counters measures and replaces).
ALTER TABLE posts ADD COLUMN like_count bigint NOT NULL DEFAULT 0;

CREATE TABLE post_likes (
    post_id    bigint      NOT NULL REFERENCES posts (id) ON DELETE CASCADE,
    user_id    bigint      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL,
    CONSTRAINT pk_post_likes PRIMARY KEY (post_id, user_id)
);

-- "Which of these posts do I like?" for a page of posts.
CREATE INDEX ix_post_likes_user_id ON post_likes (user_id, post_id);
