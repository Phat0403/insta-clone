# Tasks

## 1. Storage setup

- [ ] 1.1 Add AWS SDK v2 S3 client and presigner beans in `common` configured by `app.storage.*` (endpoint, region, bucket, path-style, credentials) and `app.media.public-base-url`; verify the api and worker both start against local compose MinIO.
- [ ] 1.2 Add a MinIO init step to local compose that creates the bucket, makes `originals/` publicly readable and sets a CORS rule allowing `PUT` with `Content-Type`/`Content-Length`/`Cache-Control` from the web dev origin; verify with `curl -X OPTIONS` that the preflight succeeds.
- [ ] 1.3 Add an R2 CORS rule for the web origin in `infra/terraform` (cloudflare provider) and document the required variables; verify with `terraform plan` that only the CORS rule changes.

## 2. Media lifecycle backend

- [ ] 2.1 Add Flyway migration for the `media` table (design D3, including the partial cleanup index) and `users.avatar_media_id`; verify with an integration test that Hibernate `validate` passes on Testcontainers Postgres.
- [ ] 2.2 Implement `POST /api/v1/media/upload-urls` (type/size validation, `PENDING` row, presigned PUT with signed Content-Type, Content-Length, Cache-Control, 15 min TTL); verify with integration tests for 201, 400 bad type, 400 oversize, 401 anonymous.
- [ ] 2.3 Apply the Valkey rate limiter (60/hour/user) to issuance; verify with an integration test that the 61st request returns 429 with `Retry-After` and creates no row.
- [ ] 2.4 Implement `POST /api/v1/media/{id}/confirm` (HeadObject checks, `UPLOADED` transition, idempotent repeat, 404 not owned, 409 missing object, 422 mismatch with object deletion); verify with Testcontainers MinIO tests that actually PUT to the presigned URL, including an expired URL and a wrong content type being refused by storage.
- [ ] 2.5 Implement the shared attach/detach operations (conditional update and error mapping from D3) with public URL building for `UPLOADED` media only; verify with unit/integration tests for each error mapping (404, 409 pending, 409 already attached).
- [ ] 2.6 Expose the new endpoints in the springdoc OpenAPI document with problem+json error schemas; verify the generated spec contains them and IDs are typed as strings.

## 3. Profile avatar

- [ ] 3.1 Implement `PUT /api/v1/me/avatar` and `DELETE /api/v1/me/avatar` (attach new, detach previous in one transaction) and add `avatarUrl` to all profile responses; verify with integration tests for set, replace (old media detached), remove, pending 409, other user's media 404.

## 4. Orphan cleanup in worker

- [ ] 4.1 Implement the scheduled cleanup job in `worker` (hourly, batch 500, delete object then row with re-checked predicate, `media.cleanup.deleted` counter); verify with a Testcontainers test using a controllable clock that 25 h old unattached and detached media are deleted from MinIO and Postgres while recent and attached media are kept.

## 5. Web

- [ ] 5.1 Regenerate API types and implement `uploadImage(file, onProgress)` (client-side type/size check, request URL, XHR PUT with progress, confirm); verify with Vitest tests mocking the API and XHR for success, rejected type, and failed confirm.
- [ ] 5.2 Add avatar change/remove controls to the edit-profile page (`/accounts/edit`) and render the avatar (fallback initials when null) wherever the profile header shows; verify with Testing Library tests for upload progress, error message, and removal.
- [ ] 5.3 Add a Playwright E2E: sign up, upload an avatar from a fixture JPEG, see it on the own profile, remove it, see the fallback; verify it passes against local compose.
- [ ] 5.4 Document the upload flow, limits and the Tier 1 EXIF/content-check gap in `docs/architecture/media.md`; verify the documented local steps work as written.

## 6. Integration check

- [ ] 6.1 Run the full backend test suite and the web unit + E2E suites locally against compose; verify all pass and a manual avatar upload works in the browser with MinIO.

## Workflow follow-up

- Archive the change after review (`openspec archive add-media-upload`) and verify `openspec/specs/media-upload` and the `user-profile` avatar requirement are present.
