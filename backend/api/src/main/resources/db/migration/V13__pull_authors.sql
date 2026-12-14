-- High-follower ("pull") authors: their posts are merged into followers' feeds at read time
-- instead of being fanned out. Set by the worker's periodic reclassification (with hysteresis),
-- never by the follow transaction. Expand only: the previous version ignores the column.
ALTER TABLE users ADD COLUMN pull_author boolean NOT NULL DEFAULT false;

-- Few rows: the demotion scan and the per-reader "which of my followees are pull authors" join.
CREATE INDEX ix_users_pull_author ON users (id) WHERE pull_author;
