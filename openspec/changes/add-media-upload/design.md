# Design

## Context

See proposal.md for motivation. Constraints from the project plan: Spring Boot api + worker modules sharing one
Postgres; S3-compatible storage (MinIO locally, Cloudflare R2 in cloud) accessed with the AWS SDK v2 client using an
endpoint override; images served through the Cloudflare CDN on `img.<domain>`; Valkey-backed rate limiting already
exists from `add-user-auth`; IDs are app-generated TSIDs serialized as strings; errors are RFC 9457 problem+json.
Tier 1 serves the original as uploaded; processing (magic-byte check, EXIF strip, variants) is Tier 2.

## Goals / Non-Goals

**Goals:**
- Image bytes never pass through the API VM.
- A small, explicit media lifecycle (`PENDING` -> `UPLOADED`, plus attached/unattached) that posts and avatars share
  and Tier 2 can extend without breaking the API.
- Storage never accumulates abandoned uploads.

**Non-Goals:**
- Content inspection (magic bytes, decompression-bomb guard), EXIF stripping, resizing, blurhash, width/height:
  all in `add-media-processing-pipeline`.
- Multipart/resumable uploads (20 MB fits a single PUT), video, client-side cropping.

## Decisions

### D1. Presigned PUT with signed Content-Type and Content-Length
`POST /api/v1/media/upload-urls` body `{contentType, sizeBytes}` returns
`{mediaId, uploadUrl, method: "PUT", headers: {Content-Type, Content-Length}, expiresAt}`. The presigner signs both
headers so storage itself rejects a different type or size; TTL 15 minutes.
*Alternatives:* presigned POST policy with `content-length-range` (not supported by R2); proxying uploads through the
API (costs VM bandwidth and memory, contradicts the capacity model).

### D2. Confirmation via HEAD, not storage events
`POST /api/v1/media/{id}/confirm` issues a `HeadObject`; checks existence, `Content-Type` and `Content-Length <= 20 MB`,
then sets `status = UPLOADED`, `uploaded_at`, `size_bytes` from storage. Mismatch -> delete object, 422, stay `PENDING`.
*Alternatives:* R2/MinIO bucket notifications (different mechanisms in each environment, more infra); trusting the
client (no ownership of truth).

### D3. Data model
`media(id bigint pk, owner_id fk users, status varchar check in ('PENDING','UPLOADED'), content_type, declared_size,
size_bytes null, object_key unique, created_at, uploaded_at null, attached_at null, detached_at null)`.
Index `(attached_at, created_at)` partial `where attached_at is null` for cleanup. `users.avatar_media_id` nullable fk.
Attaching (avatar here, posts in `add-photo-posts`) is a conditional update
`... set attached_at = now() where id = ? and owner_id = ? and status = 'UPLOADED' and attached_at is null`;
zero rows -> look up why and map to 404 (missing / not owned) or 409 (pending / already attached).
Detaching (avatar replaced/removed, post deleted) sets `attached_at = null, detached_at = now()`.
*Alternative:* a separate attachment table: unnecessary while a media item has at most one owner object.

### D4. Object keys and public URL
Key `originals/{mediaId}`; public URL `${app.media.public-base-url}/originals/{mediaId}` (local:
`http://localhost:9000/<bucket>`, cloud: `https://img.<domain>`). Objects are uploaded with
`Cache-Control: public, max-age=31536000, immutable` (signed header) since a media id's bytes never change.
Keys use the opaque TSID only, never user names or file names.
*Alternative:* content-addressed keys: needs the bytes first; Tier 2 uses them for derived variants.

### D5. Cleanup job in worker
Spring `@Scheduled` (hourly, configurable) in the `worker` module selects up to 500 media rows with
`attached_at is null and coalesce(detached_at, created_at) < now() - interval '24 hours'`, deletes the object
(idempotent on S3; a missing object is fine), then deletes the row with the same predicate re-checked so a row attached
meanwhile is kept. Loops until fewer than 500 rows. One worker instance runs in the demo; the predicate re-check makes
overlapping runs harmless. Logs/metrics: `media.cleanup.deleted` counter.
*Alternatives:* storage lifecycle rules (cannot see attachment state); a jobs table (`add-outbox-job-queue` is later).

### D6. Rate limit and status codes
Reuse the Valkey rate limiter from `add-user-auth`: key `rl:upload:{userId}`, 60 per hour -> 429 + `Retry-After`.
Codes: 400 validation, 401 unauthenticated, 404 missing/not owned (avoids probing), 409 wrong state, 422 stored object
mismatch, 429 rate limit.

### D7. Avatar endpoints
`PUT /api/v1/me/avatar {mediaId}` attaches new media and detaches the previous one in one transaction;
`DELETE /api/v1/me/avatar` detaches. Profile DTOs (`GET /api/v1/users/{username}`, `GET /api/v1/me`,
`PATCH /api/v1/me/profile` response from `add-user-profile`) gain `avatarUrl` (nullable). Display uses CSS `object-cover` in a
circle; no server-side crop in Tier 1.

### D8. Web upload helper
`uploadImage(file, onProgress)` in `web/src/media/`: validate type/size client-side (same limits, for fast feedback),
request URL, `XMLHttpRequest` PUT (fetch has no upload progress) with the returned headers, then confirm; returns the
confirmed media. Buckets need a CORS rule allowing `PUT` with `Content-Type` from the web origin: a MinIO `mc` init
step in compose and an R2 CORS rule in Terraform.

## Risks / Trade-offs

- [Declared type trusted in Tier 1; a non-image body labeled `image/jpeg` is stored] -> served with the declared
  image content type plus `X-Content-Type-Options: nosniff` at the CDN; real validation arrives in Tier 2.
- [Originals keep EXIF incl. GPS in Tier 1] -> documented known gap; Tier 2 strips metadata. The web client can
  warn in the upload UI.
- [Objects of `PENDING` media are publicly reachable if the key is guessed] -> keys are unpublished until `UPLOADED`,
  and unattached objects are deleted within ~25 h.
- [Deleted media may stay in CDN cache] -> acceptable for a demo; CDN purge is out of scope.
- [Clock skew between api and storage shortens URL validity] -> 15 min TTL leaves margin.

## Migration Plan

Additive Flyway migration (new table, nullable column), so rollback to the previous image is safe. Bucket CORS is
applied before the web release that uses it.
