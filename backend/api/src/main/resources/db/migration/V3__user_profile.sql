-- Profile fields. varchar(n) limits count characters (code points), matching the API rules.
-- Counters are stored on the row so a profile read is one lookup; add-follow-graph and
-- add-photo-posts keep them current in the same transaction as the change they count.
ALTER TABLE users
    ADD COLUMN display_name    varchar(50),
    ADD COLUMN bio             varchar(150),
    ADD COLUMN post_count      integer NOT NULL DEFAULT 0,
    ADD COLUMN follower_count  integer NOT NULL DEFAULT 0,
    ADD COLUMN following_count integer NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_users_post_count_non_negative CHECK (post_count >= 0),
    ADD CONSTRAINT ck_users_follower_count_non_negative CHECK (follower_count >= 0),
    ADD CONSTRAINT ck_users_following_count_non_negative CHECK (following_count >= 0);
