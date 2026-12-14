-- post_media.media_id did not cascade. Deleting a user deletes their media (owner cascade) and
-- their posts (author cascade) in an undefined order, so media could disappear while post_media
-- still referenced it. A media row belongs to one post, so the link goes with the media row.
ALTER TABLE post_media DROP CONSTRAINT post_media_media_id_fkey;
ALTER TABLE post_media
    ADD CONSTRAINT post_media_media_id_fkey FOREIGN KEY (media_id) REFERENCES media (id) ON DELETE CASCADE;
