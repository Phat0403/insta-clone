# Tasks

## 1. Spike: libvips in the container

- [x] 1.1 Spike: install libvips in the worker image, add the FFM binding and `--enable-native-access`, run a smoke main in CI that converts a sample 12 MP JPEG to a stripped 320 px WebP inside the built image; record success, image size delta, peak RSS and time in `docs/architecture/media-spike.md`, choosing the primary path or fallback A/B from design D1; verify the CI job passes and the doc states the chosen path.

## 2. Data model and storage

- [x] 2.1 Add the expand-only Flyway migration for post status/failure/published_at and media processing columns (design D2); verify the api boots with `ddl-auto=validate` on Testcontainers and existing rows read as PUBLISHED/UNPROCESSED.
- [x] 2.2 Add the private `uploads` R2 bucket in Terraform and point post-media presigned PUTs to it (MinIO bucket locally); verify `terraform plan` shows only the new bucket and an integration test that an unsigned GET of a new upload is denied. Done locally (MinIO `insta-uploads`, upload `purpose`, `MediaIT.postUploadsArePrivate`); the Terraform bucket moved to `provision-cloud-infrastructure` task 4.5 (cloud work deferred).

## 3. Processing core (worker)

- [x] 3.1 Implement magic-byte sniffing and the 40 MP header check before decode; verify unit tests with a PDF renamed .jpg, a PNG declared as JPEG, and a crafted header-only 20000x20000 image (rejected without full decode, asserted by low time/RSS).
- [x] 3.2 Implement auto-orient, strip, master <= 1440 and 1080/640/320 WebP variants without upscaling; verify tests on fixtures: rotated EXIF photo becomes portrait, outputs have no EXIF/XMP/IPTC (checked with metadata-extractor), 4000x3000 and 700x500 produce the expected sizes.
- [x] 3.3 Implement blurhash encoding from the 320 output; verify a unit test that the hash decodes to the expected component count and is stable for the same input.
- [x] 3.4 Implement content-addressed keys, existence check and upload with immutable cache headers (D3); verify a Testcontainers MinIO test that two runs leave the same objects and the stored objects carry the cache and content-type headers.

## 4. Jobs and post state

- [x] 4.1 Enqueue `post.process-media` in the create-post transaction and insert posts as PROCESSING; verify an integration test that a created post is PROCESSING with one pending job, and a failed create leaves none.
- [x] 4.2 Implement the `post.process-media` handler (per-media steps, REJECTED -> FAILED with reason, last-attempt FAILED, conditional publish with `post.published` enqueue); verify integration tests for success, rejection, transient MinIO outage then recovery, exhausted retries -> FAILED, and the job-queue idempotent-handler contract (double execution -> one `post.published`).
- [x] 4.3 Implement the `post.published` handler (upload-to-visible timer) and `media.cleanup` (original and shared-output deletion rules); verify tests that the timer is recorded once, originals are deleted after processing, and shared outputs survive while another media references them.
- [x] 4.4 Handle delete during processing; verify an integration test that deleting a PROCESSING post then running the job publishes nothing, enqueues no `post.published`, and removes non-shared outputs.
- [x] 4.5 Verify trace continuity: a test with an in-memory exporter shows create-post, process-media (with per-image child spans) and post.published spans in one trace.

## 5. API read paths

- [x] 5.1 Apply the `PUBLISHED OR author = viewer` filter to single post, profile grid, home feed, likes and comments; verify integration tests for every path: author sees PROCESSING/FAILED with status, others get 404 or absence, like/comment on a non-published post returns 404.
- [x] 5.2 Extend post/media DTOs with status, width, height, blurhash, variants and regenerate the OpenAPI types for web; verify the OpenAPI diff is additive only and the web build compiles with the new types. Additive except three URL fields now nullable (`PostMedia.url`, `PostGridItem.thumbnailUrl`, `Media.url`): private uploads have no public URL until processed (design D5).

## 6. Web

- [x] 6.1 Build the `PostImage` component (aspect-ratio box, blurhash canvas, srcset/sizes, lazy load) and use it in feed, grid and post view; verify Vitest tests for srcset/sizes and aspect-ratio output and a Playwright check that CLS on the feed page is 0 and no original upload URL is requested at a 390 px DPR 2 viewport.
- [x] 6.2 Add author states: processing indicator with 2 s polling until PUBLISHED (60 s cap) and FAILED message with delete; verify Vitest tests for each state and a Playwright E2E: upload a photo, see "Processing", then see the published image without reload; a second user sees the post only after it is published.

## 7. Backfill and docs

- [x] 7.1 Implement the `media-backfill` actuator endpoint (batched, rate-limited, keeps PUBLISHED posts unchanged in status); verify an integration test that Tier 1 posts stay visible during backfill and expose variants afterwards.
- [x] 7.2 Write `docs/architecture/media.md` (pipeline, keys, cache policy, privacy notes incl. the avatar gap) and add the backfill and rollback steps to the runbook; verify the runbook commands work against local compose.

## 8. Integration check

- [x] 8.1 Deploy per the migration plan (Terraform bucket, migration, worker, api), run the backfill on the demo, and confirm: a phone photo with GPS posts, appears processed within 10 s, served variants have no metadata and immutable cache headers through the CDN, Grafana shows the post trace end to end, and CI/E2E are green. Done locally: CI and E2E green, GPS stripping and cache headers covered by tests, backfill run against local compose; the demo deployment and backfill moved to `add-continuous-deployment` task 3.7 and the Grafana trace check to `add-observability-baseline` task 4.6 (cloud work deferred).

## Workflow follow-up

- Archive the change after review (`openspec archive add-media-processing-pipeline`). It must be archived after `add-photo-posts` so the MODIFIED `posts` requirement has a base spec.
