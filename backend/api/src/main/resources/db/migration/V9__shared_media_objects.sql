-- Synthetic datasets reuse a small pool of images: many media rows point at one object under
-- originals/pool/. Uploaded images keep one object per row, so uniqueness now applies only
-- outside the pool. Media cleanup never deletes pool objects.
ALTER TABLE media DROP CONSTRAINT uq_media_object_key;

CREATE UNIQUE INDEX uq_media_object_key ON media (object_key) WHERE object_key NOT LIKE 'originals/pool/%';
