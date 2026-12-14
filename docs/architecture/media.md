# Media pipeline

Post images are processed in the background before anyone but their author sees them. Uploads stay
private; what the world downloads are metadata-free WebP copies in a few sizes, cached forever.
Spike results: [media-spike.md](media-spike.md). Operations: [../runbooks/media-pipeline.md](../runbooks/media-pipeline.md).

## Flow

```mermaid
sequenceDiagram
    participant B as Browser
    participant A as api
    participant S as Storage
    participant W as worker
    B->>A: POST /media/upload-urls (purpose post)
    A-->>B: presigned PUT to the private uploads bucket
    B->>S: PUT original
    B->>A: POST /media/{id}/confirm
    B->>A: POST /posts
    A->>A: insert post PROCESSING + job post.process-media (one transaction)
    W->>S: download original (hashing it)
    W->>W: libvips: sniff, size check, orient, strip, resize, WebP, blurhash
    W->>S: PUT outputs under m/<sha256>/v1/ (skipped if present)
    W->>A: media PROCESSED + job media.cleanup (original) ... then post PUBLISHED + job post.published
    B->>A: GET /posts/{id} every 2 s while PROCESSING
```

## Post states

```mermaid
stateDiagram-v2
    [*] --> PROCESSING: create (author only)
    PROCESSING --> PUBLISHED: every image processed
    PROCESSING --> FAILED: an image rejected, or retries exhausted
    PUBLISHED --> [*]: delete
    FAILED --> [*]: delete
    PROCESSING --> [*]: delete (processing then publishes nothing)
```

Every read path (post by id, profile grid, home feed, likes, comments) applies
`status = 'PUBLISHED' OR author_id = :viewer`: others get 404 or absence, the author sees the state.
`users.post_count` counts published posts: it moves when a post is published and when a published
post is deleted. Publishing is one conditional update (`WHERE status = 'PROCESSING'`) in the same
transaction as enqueuing `post.published`, so downstream work runs exactly once and never for
deleted or failed posts (`PostPublisher`).

## Processing (worker)

`ImagePipeline` on libvips (`vips-ffm`):

1. **Type from content.** Magic bytes decide (`FF D8 FF`, `89 PNG`, `RIFF....WEBP`), never the
   declared type or name; only that format's loader opens the file. Untrusted libvips loaders stay
   blocked.
2. **Bomb guard.** The header is read lazily; more than 40 megapixels is rejected before decoding.
3. **Outputs.** Shrink-on-load thumbnails, auto-rotated from EXIF, metadata stripped: a master of
   at most 1440 px on the long edge (WebP q82) and 1080, 640 and 320 px wide variants (q80),
   never upscaled. A 4x3 blurhash from a 32 px copy. Stored dimensions are upright.
4. **Outcome.** Unsupported, oversized or broken images make the media REJECTED and the post
   FAILED with a reason the author sees (the job succeeds: retrying cannot help). Other errors
   (storage down) are retried with backoff (8 attempts); on the last one the post becomes FAILED
   ("processing is not available"), so it never stays PROCESSING forever.

Each image is an observation `media.process` with `media.download`, `media.render` and
`media.upload` inside it: spans in the create-post trace and timers in metrics.
`posts.upload_to_visible` (created to published) is recorded by `post.published`.

## Storage

| What | Where | Access |
| --- | --- | --- |
| Post originals | uploads bucket, `originals/<mediaId>` | private; deleted after processing |
| Avatars, pre-pipeline originals, synthetic pool | public bucket, `originals/...` | public, served as uploaded |
| Outputs | public bucket, `m/<sha256 of original>/v<version>/<name>.webp` | public |

- **Content- and settings-addressed keys.** The same original always maps to the same keys, and
  `ImagePipeline.VERSION` is part of them, so new settings never overwrite old outputs. A retry,
  a crash or a second post with the same photo writes nothing new: the worker checks each key
  (HEAD) before uploading.
- **Cache policy.** Every object is written with `Cache-Control: public, max-age=31536000, immutable`
  and the right `Content-Type` (`image/webp` for outputs): bytes under a key never change.
- **Deletion** (`media.cleanup`, references checked when the job runs):
  - an original goes once no unprocessed media row points at it (pool originals never);
  - outputs go once no media row has their hash, so identical images in other posts keep them.
- Deleting a post deletes its media rows at once and enqueues the cleanup. A post deleted while
  its job runs publishes nothing, and the job cleans up the outputs it had already uploaded.
- Never-attached uploads and replaced avatars are swept hourly after 24 h (`MediaCleanupJob`).

## API and web

`PostMedia` carries `url` (the master; null while a private upload is processed), `width`,
`height`, `blurhash` and `variants` (`{width, url}`, narrowest first, master included). Grid items
carry a tile-sized `thumbnailUrl` (the 640 variant), `status` and `blurhash`.

The web `PostImage` renders `srcset` from the variants with
`sizes="(max-width: 640px) 100vw, 600px"`, lazy loading and async decoding; the carousel box gets
the first image's stored aspect ratio (clamped to 4:5 ... 1.91:1) before anything loads, and the
blurhash fills it until the image arrives, so nothing shifts. The author's PROCESSING posts show
an indicator and are polled every 2 s for up to 60 s; FAILED posts show the reason and a delete
button.

## Privacy notes

- **Uploads never leave the private bucket**; only stripped outputs are public.
- **Outputs carry no EXIF, XMP or IPTC**, GPS included (tested with metadata-extractor).
- **Avatar gap:** avatars are still served as uploaded, with whatever metadata the file has
  (including GPS). They can reuse this pipeline later; until then this is a known gap.
- **Known race:** if a post is deleted at the same moment another post with byte-identical
  content is being processed, the cleanup can remove outputs the second post then references.
  This needs two uploads of the same file within seconds and a delete in between; the backfill
  can repair it by reprocessing.

## Backfill

Images from before the pipeline (Tier 1 uploads, the synthetic dataset) are served as uploaded
until processed. The worker's `mediabackfill` operator endpoint enqueues `post.process-media` for
published posts with unprocessed media in batches of 1,000 with a pause between batches. Posts stay
PUBLISHED throughout and trigger no `post.published`; media sharing one original (the synthetic
pool) are decoded once and the rest copy that result.
