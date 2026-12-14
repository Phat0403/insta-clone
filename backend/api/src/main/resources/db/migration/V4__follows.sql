-- The follow graph. The pair is the identity (no surrogate id): the primary key serves
-- "whom does X follow" (feed) and the batch "does the viewer follow these ids" lookup.
CREATE TABLE follows (
    follower_id bigint      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    followee_id bigint      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_follows PRIMARY KEY (follower_id, followee_id),
    CONSTRAINT ck_follows_not_self CHECK (follower_id <> followee_id)
);

-- Followers list of X, newest first (keyset on created_at, follower_id).
CREATE INDEX ix_follows_followee_created ON follows (followee_id, created_at DESC, follower_id DESC);
-- Following list of X, newest first.
CREATE INDEX ix_follows_follower_created ON follows (follower_id, created_at DESC, followee_id DESC);
