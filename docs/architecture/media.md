# Media uploads

Images go from the browser straight to object storage; the API only hands out permission and
checks the result. Bytes never pass through the API VM, which is what the capacity model needs at
~100k photos a day. The behaviour contract is `openspec/specs/media-upload/spec.md`.

```mermaid
sequenceDiagram
    participant B as Browser
    participant A as API
    participant S as Storage (MinIO / R2)
    B->>A: POST /api/v1/media/upload-urls {contentType, sizeBytes}
    A->>A: validate, rate limit, insert media (PENDING)
    A-->>B: {mediaId, uploadUrl, headers, expiresAt}
    B->>S: PUT uploadUrl (signed Content-Type, Content-Length, Cache-Control)
    S-->>B: 200
    B->>A: POST /api/v1/media/{id}/confirm
    A->>S: HEAD originals/{id}
    A->>A: type and size match -> UPLOADED
    A-->>B: {id, status: UPLOADED, url}
    B->>A: PUT /api/v1/me/avatar {mediaId}
```

## Rules

| Rule | Value |
|---|---|
| Types | `image/jpeg`, `image/png`, `image/webp` |
| Size | 1 byte to 20 MB (20,971,520 bytes) |
| Upload URL lifetime | 15 minutes |
| Upload URLs per user | 60 per hour (Valkey rate limit `upload-user`) |
| Object key | `originals/{mediaId}`: the opaque id only, never a user or file name |
| Cache header | `public, max-age=31536000, immutable`: a media id's bytes never change |
| Grace before cleanup | 24 hours unattached |

- **Presigned PUT:** the content type, length and cache header are part of the signature, so
  storage itself refuses a PUT with a different type or size, or after the URL expired.
- **Confirm:** a `HEAD` on the object. Missing object: 409, stays `PENDING`. Different type or over
  20 MB: the object is deleted, 422, stays `PENDING`. Confirming again is a no-op.
- **Ownership:** someone else's media id, or one that does not exist, is always 404, so ids cannot
  be probed.
- **Attach / detach:** an avatar (and later a post) attaches media with one conditional `UPDATE`
  (owner, `UPLOADED`, not attached). Replacing or removing an avatar detaches the previous one.
- **Public URLs** are only ever returned for `UPLOADED` media: `${app.media.public-base-url}/originals/{id}`.
- **Cleanup:** the worker runs hourly (minute 15), deleting media that was never attached or was
  detached more than 24 hours ago, in batches of 500: objects first, then rows with the predicate
  re-checked so something attached in between survives. Metric `media.cleanup.deleted`.

## Two storage endpoints

`app.storage.endpoint` is where the applications reach storage; `app.storage.public-endpoint` is
where browsers reach it and what upload URLs are signed for. Locally inside Docker they differ
(`http://minio:9000` vs `http://localhost:19000`); with R2 both are the R2 S3 endpoint and images
are served through the CDN on `img.<domain>` (`app.media.public-base-url`).

The S3 client only sends checksums when an operation requires them: the AWS SDK's default
"flexible checksums" are not handled the same way by every S3-compatible store.

## Local setup

`docker compose -f deploy/compose.dev.yaml up -d` starts MinIO on http://localhost:19000 (console
on 19001, user `insta`, password `insta-dev-secret`). The one-shot `minio-init` service creates the
`insta-media` bucket and makes `originals/` publicly readable; nothing else in the bucket is.
Community MinIO has no per-bucket CORS, so `MINIO_API_CORS_ALLOW_ORIGIN=http://localhost:5173`
allows browser uploads from the web dev server. In the cloud the R2 bucket gets a CORS rule for the
web origin (`provision-cloud-infrastructure`).

Check the CORS preflight:

```sh
curl -i -X OPTIONS -H "Origin: http://localhost:5173" -H "Access-Control-Request-Method: PUT" \
  -H "Access-Control-Request-Headers: content-type,cache-control" \
  http://localhost:19000/insta-media/originals/x
```

## Known gaps until the media pipeline (Tier 2)

- **The declared type is trusted.** A non-image body labelled `image/jpeg` is stored and served as
  `image/jpeg`. The CDN adds `X-Content-Type-Options: nosniff`; `add-media-processing-pipeline`
  checks the real bytes (magic numbers) and rejects anything that is not an image.
- **Photos keep their metadata, including GPS location.** The pipeline strips EXIF; until then
  originals are served as uploaded.
- **No resizing.** Feeds download the original; the pipeline adds 1080/640/320 px WebP variants.
- **Deleted media can stay in the CDN cache** until it expires; purging is out of scope.
