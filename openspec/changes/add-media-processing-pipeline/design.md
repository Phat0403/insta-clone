# Design

## Context

See proposal.md - Why. Tier 1 (changes 9-13): clients upload originals (JPEG/PNG/WebP, <= 20 MB) with presigned PUT; media rows go PENDING -> UPLOADED; posts are visible immediately and serve the original through the Cloudflare CDN (`img.<domain>` on the R2 bucket). Change 17 provides the `jobs` queue (atomic enqueue, leases, backoff, dead state, trace propagation, idempotent-handler contract). The worker runs on the shared `e2-medium` VM (2 vCPU, 4 GB) next to api, Valkey, Caddy and the collector, so memory per image matters. SLO later: upload-to-visible p95 < 10 s.

## Goals / Non-Goals

**Goals:**
- Safe image handling (type sniffing, bomb guard, metadata strip) and small, cacheable outputs.
- Post state machine PROCESSING -> PUBLISHED | FAILED with retry safety.
- Clean hook (`post.published`) for fan-out in change 19.
- Web rendering with srcset, blurhash, reserved aspect ratio.

**Non-Goals:**
- Avatars: they keep the Tier 1 flow (original, public). Recorded as a risk below; not in the plan's Tier 2 scope.
- Video, AVIF, manual crop/filters, retry button for FAILED posts.
- Automatic deletion of FAILED posts (author deletes them).

## Decisions

### D1. Spike first: libvips via FFM in the container
Task 1.1 builds the worker image on `eclipse-temurin:25-jre` (Ubuntu) with `libvips42t64` from apt, adds the `vips-ffm` binding, and runs a smoke main in CI that converts a sample JPEG to a 320 px WebP inside the image. JVM flag `--enable-native-access=ALL-UNNAMED` added to the worker entrypoint. Results (works?, image size delta, RSS while converting a 12 MP photo, time) recorded in `docs/architecture/media-spike.md`.
- Fallback A (if the FFM binding fails to load or crashes): call the same libvips via its CLI (`vips thumbnail`/`vips copy`) with `ProcessBuilder` from the worker. Same library and outputs, process isolation, slightly more latency.
- Fallback B (if libvips is unusable in the image): TwelveMonkeys ImageIO for decode/resize + `cwebp` binary for WebP encode. Slower and more memory; only if A also fails.
- Alternatives considered: Thumbnailator/pure ImageIO (no good WebP encoder, high heap use), external image service like imgproxy (another deployable on a 4 GB VM), Cloudflare Images (paid per image, and hides the problem this project is meant to show).

### D2. Data model (Flyway, expand-only)
- `posts.status text not null default 'PUBLISHED'` plus `failure_reason text null`, `published_at timestamptz null`; existing rows become PUBLISHED; new posts inserted as `PROCESSING` explicitly. Index for grid/feed reads updated to include the status predicate.
- `media`: `content_sha256 bytea null`, `width int`, `height int`, `blurhash text`, `variants jsonb` (list of `{width, key}` plus master), `processing_state text` (`UNPROCESSED|PROCESSED|REJECTED`), `rejection_reason text`, `original_bucket text`.
- Contract step (making columns non-null after backfill) is out of scope; nullable columns are safe for old images.

### D3. Storage layout
- New private R2 bucket `uploads` (Terraform), no public domain; presigned PUT for post media targets it. Avatars keep using the public bucket.
- Outputs in the public bucket under `m/<sha256(original)>/v<pipelineVersion>/<name>.webp` with names `master`, `w1080`, `w640`, `w320` (master is WebP too, quality 82; variants quality 80). Pipeline version bumps when settings change, so keys stay content- and settings-addressed.
- Uploaded with `Cache-Control: public, max-age=31536000, immutable` and `Content-Type: image/webp`. Before writing, the handler checks object existence (HEAD) and skips existing keys.
- Shared outputs (same original in two posts, e.g. the synthetic image pool) are deleted only when no media row references that hash.

### D4. Jobs
- `post.process-media` (payload `postId`), enqueued in the create-post transaction; one job per post, processing media sequentially; lease 2 min; max attempts 8. Handler steps per media: skip if PROCESSED -> read original (stream to temp file) -> sniff magic bytes (`FF D8 FF`, `89 50 4E 47`, `RIFF....WEBP`) -> open with the matching loader only (no generic loader; `VIPS_BLOCK_UNTRUSTED=1`) -> header width*height > 40,000,000 -> reject -> autorotate -> thumbnail to 1440 / 1080 / 640 / 320 with shrink-on-load, `strip=true`, skipping widths > source -> blurhash (4x3 components) from the 320 output -> upload -> mark PROCESSED in Postgres.
- Rejection (type, size, decode error) marks media REJECTED and the post FAILED with a user-facing reason, and completes the job successfully (a final outcome, not a retry).
- Transient errors throw -> queue retry. On the last attempt (`JobContext.isLastAttempt()`, added to the job-queue context in change 17's design), the handler marks the post FAILED ("processing unavailable") before rethrowing so the job goes DEAD and the post does not stay PROCESSING forever.
- Publish: in one transaction with the completion: `UPDATE posts SET status='PUBLISHED', published_at=now() WHERE id=? AND status='PROCESSING'`; only if 1 row changed, enqueue `post.published`. The conditional update makes the trigger exactly-once and skips deleted/FAILED posts.
- `post.published` handler in this change records the `posts.upload_to_visible` timer (`published_at - created_at`) and logs the publish within the same trace; change 19 adds fan-out to it.
- `media.cleanup` (payload content hash + original key) enqueued on post delete and after processing: deletes the original when no UNPROCESSED media references it, and outputs when no media references the hash.
- Concurrency: per-type limit 2 for `post.process-media` and libvips cache/threads limited (`vips_cache_set_max(0)`, concurrency 1) to keep worker RSS under ~600 MB on the shared VM.

### D5. API and read paths
- Post DTO gains `status` (only meaningful to the author), media gain `width`, `height`, `blurhash`, `variants[{width,url}]`; existing `url` points to the master once processed (original until then for backfill-era posts).
- Every read path (single post, profile grid, home feed, likes, comments, counts) filters `status='PUBLISHED' OR author_id=:viewer`; non-author access to a non-published post returns 404 problem+json.
- Signed GET URLs are not needed: the author's PROCESSING post renders a placeholder, not the original.

### D6. Web
- `PostImage` component: wrapper with CSS `aspect-ratio: width / height`; blurhash decoded (npm `blurhash`) to a small canvas as background; `<img srcset="... 320w, ... 640w, ... 1080w" sizes="(max-width: 640px) 100vw, 600px" loading="lazy" decoding="async">`, fading in on load.
- Author views: PROCESSING tile shows spinner + "Processing"; TanStack Query refetches the post every 2 s while PROCESSING (stops after 60 s and shows "Still processing, check back"). FAILED shows reason + delete button.

### D7. Backfill
Actuator endpoint `media-backfill` on the worker management port enqueues `post.process-media` for posts with UNPROCESSED media in batches of 1,000 (rate-limited). For already PUBLISHED posts the handler adds variants but does not change status, and enqueues no `post.published`. Used on the demo and on the synthetic dataset in the load environment (shared pool images are processed once thanks to content-addressed keys).

### D8. Tracing
create-post request span -> `job post.process-media` span (child spans per image: decode, resize, upload) -> `job post.published` span: one trace via change 17's propagation.

## Implementation notes

- D1: the spike passed on the worker's existing Alpine base (`apk add vips`, libvips 8.18) with
  `vips-ffm` 1.11.2; no Ubuntu base needed (`docs/architecture/media-spike.md`).
- D3: uploads declare a `purpose` (`post` default, `avatar`); post uploads go to the private
  bucket, avatars to the public one, and an avatar cannot be set from a post upload (409
  `media-not-for-avatar`).
- D4: the per-type limit is a semaphore around the libvips step (`app.media.processing.concurrency`,
  2) rather than a claim-time limit in the queue; `VIPS_CONCURRENCY=1` in the image. Deleting a post
  deletes its media rows at once (an image belongs to one post) and enqueues `media.cleanup` with
  the original keys and content hashes. `users.post_count` counts published posts: incremented by
  the publish step, decremented only when a published post is deleted. Media rows sharing a pool
  original reuse the first processed result without decoding. The blurhash is computed from a
  32 px shrink-on-load copy instead of the 320 output: with 4x3 components the result is the
  same, and reading 32 x 32 pixels into Java is far cheaper.
- D5: `PostMedia.url`, `PostGridItem.thumbnailUrl` (now the 640 variant) and `Media.url` are
  nullable: a private upload has no public URL until processed. `variants` includes the master.
  The grid/feed index is unchanged: non-published rows are rare, so the status predicate filters
  a handful of rows after the `(author_id, id)` scan.
- D7: the actuator endpoint id is `mediabackfill` (Boot warns on `-` in ids).

## Risks / Trade-offs

- [FFM binding fails in container] -> spike first, fallbacks A/B (D1).
- [Memory on the shared 4 GB VM] -> shrink-on-load, sequential access, concurrency 2, limited vips cache, container memory limit on the worker; measured in the spike.
- [Upload-to-visible > 10 s under load] -> measured by load tests (change 22); options: per-image jobs in parallel, larger VM.
- [Rollback to the previous api image shows PROCESSING posts to others with private originals (broken images)] -> rollback window is short; worker keeps publishing; documented in the runbook.
- [Avatars keep EXIF/GPS] -> known privacy gap, documented in `docs/architecture/media.md`; avatars can reuse this pipeline later.
- [Malicious images exploit decoders] -> magic-byte allowlist, explicit loaders, untrusted loaders blocked, image libraries kept updated by Dependabot/apt in CI image builds.

## Migration Plan

1. Terraform: create the private `uploads` bucket. 2. Migration (expand) before rollout. 3. Deploy worker (handler) first, then api (status filter + presign to private bucket). 4. Run backfill; when it reports zero UNPROCESSED media, Tier 1 originals in the public bucket get deleted by `media.cleanup`. Rollback: previous images ignore the new columns; posts stay; re-deploy forward to resume.
