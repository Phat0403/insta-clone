# Proposal

## Why

Photo posts and profile avatars both need images, and images must not stream through the single small API VM
(image delivery is the biggest cost driver in the capacity model). Clients therefore upload directly to object storage
with a presigned URL, and the server only tracks and validates the result. This is the first piece of the media
pipeline that Tier 2 (`add-media-processing-pipeline`) later extends.

## What Changes

- New authenticated endpoint that issues a short-lived presigned PUT URL for one image and creates a `PENDING` media
  record owned by the caller. Only JPEG, PNG and WebP up to 20 MB are accepted; issuance is rate limited per user.
- New endpoint that confirms an upload: the server checks the object exists in storage and matches the declared type
  and size, then moves the media to `UPLOADED`. Only `UPLOADED` media owned by the caller can be attached elsewhere.
- Uploaded originals are served publicly through the CDN image domain (`img.<domain>`; MinIO locally).
- Scheduled cleanup in the worker deletes media (object + record) that has not been attached for more than 24 hours.
- Profile avatar: a user can set their avatar from their own uploaded media, replace it, or remove it; profiles expose
  the avatar URL.
- Web: reusable upload helper (request URL, PUT with progress, confirm) and avatar change/remove on the edit-profile page.
- Tests: unit, integration (Testcontainers Postgres + Valkey + MinIO), worker cleanup test, Playwright E2E for
  changing the avatar.

## Capabilities

### New Capabilities

- `media-upload`: direct-to-storage image upload via presigned URL, upload confirmation, type/size limits, ownership,
  public delivery of uploaded originals, and cleanup of unattached uploads.

### Modified Capabilities

- `user-profile`: ADDED requirement "Profile avatar" (set, replace, remove the avatar using own uploaded media). The
  capability is created by `add-user-profile`; this change only adds a requirement.

## Impact

- Depends on `add-user-auth` (authenticated caller, Valkey-backed rate limiter) and `add-user-profile` (profile
  read/edit endpoints and edit-profile page that gain the avatar). Builds on `bootstrap-project-skeleton` (compose with
  MinIO, api/worker modules) and uses the R2 bucket and image domain from `provision-cloud-infrastructure`.
- Backend: new `media` table (Flyway), S3 client + presigner configuration in `common`, media endpoints in `api`,
  cleanup job in `worker`, `avatar_media_id` column on users.
- API: `POST /api/v1/media/upload-urls`, `POST /api/v1/media/{mediaId}/confirm`, `PUT /api/v1/me/avatar`,
  `DELETE /api/v1/me/avatar`; profile responses gain `avatarUrl`.
- Infra: bucket CORS rule allowing browser `PUT` from the web origin (MinIO init in compose; R2 rule in Terraform).
- Consumers: `add-photo-posts` attaches media to posts; `add-media-processing-pipeline` extends the lifecycle.
