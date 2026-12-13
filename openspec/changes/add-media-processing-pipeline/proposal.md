# Proposal

## Why

Tier 1 serves the uploaded original to everyone: a 3 MB photo per image makes feeds slow and the CDN bill the biggest cost (~10 TB/day at the design target), originals keep EXIF GPS data (privacy leak), nothing checks that the bytes really are an image, and keeping originals forever costs ~110 TB/year versus ~18 TB/year for a capped master. Now that the job queue exists (change 17), images can be processed in the background before a post becomes public.

## What Changes

- Post lifecycle **PROCESSING -> PUBLISHED | FAILED** replaces "visible immediately": a new post is visible only to its author (with its state) until processing succeeds. **BREAKING** for clients that expected immediate public visibility; the API change itself is additive (`status` field).
- A worker job per post, enqueued in the create-post transaction, that for each image: checks the real type by magic bytes (JPEG/PNG/WebP), rejects images over 40 megapixels before full decode, auto-orients, strips all metadata, writes a master capped at 1440 px long edge plus 1080/640/320 px WebP variants (never upscaled), stores width/height and a blurhash.
- Deterministic, content-addressed output keys with immutable cache headers, so retries never create duplicates and the CDN can cache forever.
- Originals move to a private uploads bucket and are deleted after processing; they are never served publicly again.
- Transition to PUBLISHED records a `post.published` job (upload-to-visible metric now; fan-out in change 19); FAILED posts never trigger it.
- Web: responsive `srcset` from variants, blurhash placeholder, reserved aspect ratio (no layout shift), processing and failed states shown to the author.
- Backfill of Tier 1 media (including synthetic data) to variants without hiding already published posts.
- First task: a spike proving libvips through a Java FFM binding runs in the worker container image, with a documented fallback.

## Capabilities

### New Capabilities
- `media-processing`: background validation, sanitization, resizing and variant delivery of post images, post state transitions driven by processing, and responsive image rendering on the web.

### Modified Capabilities
- `posts`: requirement "Post visibility after creation" changes from immediate visibility to PROCESSING -> PUBLISHED | FAILED visibility (author sees the processing state; others only after PUBLISHED).

## Impact

- Code: `worker` (processing handler, libvips binding, blurhash, backfill, cleanup), `api` (post status, read-path filters, extended post/media DTOs, presign to the private bucket), `common` (shared media model), `web` (image component, post states, polling), Flyway migration (post status, media processing columns), worker Dockerfile (libvips), Terraform (private R2 uploads bucket).
- API: additive fields on post and media responses (`status`, `width`, `height`, `blurhash`, `variants`); posts of others in PROCESSING/FAILED return 404.
- Dependencies: libvips (native) + a Java FFM binding (e.g. vips-ffm); a blurhash encoder (worker) and decoder (web).
- Depends on earlier changes: `add-outbox-job-queue` (jobs, retries, tracing), and through it `add-photo-posts` (posts capability being modified), `add-media-upload` (upload flow and media rows), `add-naive-home-feed` (feed read path gets the status filter), `add-observability-baseline`, `provision-cloud-infrastructure` (R2, Terraform).
- Consumed by: `add-fanout-timelines` (fan-out after PUBLISHED), `measure-feed-and-media`, `add-slo-alerts` (upload-to-visible SLO).
