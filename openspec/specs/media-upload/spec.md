# media-upload Specification

## Purpose

Lets signed-in users upload images directly to object storage and turn them into validated, owned media that posts
and avatars can reference, without image bytes passing through the API servers.

## Requirements

### Requirement: Upload URL issuance
The system SHALL let an authenticated user request an upload for one image by declaring its content type and size in bytes. On success it SHALL create a media item owned by that user in state `PENDING` and return the media id (as a string), a presigned URL accepting a single HTTP PUT of the declared type and size, the headers the client must send, and the URL expiry time.

#### Scenario: Upload URL issued
- **WHEN** an authenticated user requests an upload for `image/jpeg` of 2,000,000 bytes
- **THEN** the response is 201 with a media id string, a PUT URL, required headers and an expiry, and the media item is `PENDING` and owned by that user

#### Scenario: Anonymous request rejected
- **WHEN** a request for an upload URL has no valid access token
- **THEN** the response is 401 and no media item is created

### Requirement: Allowed image types and size
The system SHALL accept uploads only for content types `image/jpeg`, `image/png` and `image/webp` with a declared size between 1 byte and 20 MB (20,971,520 bytes) inclusive, and SHALL reject any other request with a 400 problem response naming the invalid field, without creating a media item.

#### Scenario: Unsupported type rejected
- **WHEN** a user requests an upload for `image/gif`
- **THEN** the response is 400 identifying the content type as invalid and no media item is created

#### Scenario: Oversized upload rejected
- **WHEN** a user requests an upload for `image/png` of 20,971,521 bytes
- **THEN** the response is 400 identifying the size as invalid and no media item is created

### Requirement: Presigned URL expiry
A presigned upload URL SHALL expire 15 minutes after issuance, and storage SHALL reject a PUT whose content type or size differs from what was declared.

#### Scenario: Expired URL refused
- **WHEN** a client sends the PUT more than 15 minutes after the URL was issued
- **THEN** storage rejects the upload and the media item stays `PENDING`

#### Scenario: Different content type refused
- **WHEN** a client uses a URL issued for `image/jpeg` to PUT a body with content type `image/png`
- **THEN** storage rejects the upload

### Requirement: Upload URL rate limit
The system SHALL limit each user to 60 upload URL issuances per rolling hour and SHALL answer requests beyond the limit with 429 and a `Retry-After` header, without creating a media item.

#### Scenario: Limit exceeded
- **WHEN** a user who received 60 upload URLs in the last hour requests another one
- **THEN** the response is 429 with a `Retry-After` header and no media item is created

### Requirement: Upload confirmation
After uploading, the owner SHALL confirm the media. The system SHALL move it from `PENDING` to `UPLOADED` only if the object exists in storage with the declared content type and a size within the allowed limit. Confirming an already `UPLOADED` media item SHALL succeed without change.

#### Scenario: Confirmation succeeds
- **WHEN** the owner confirms a `PENDING` media item whose object was uploaded as declared
- **THEN** the response is 200 with the media in state `UPLOADED` and its public URL

#### Scenario: Object missing
- **WHEN** the owner confirms a media item whose object does not exist in storage
- **THEN** the response is 409 and the media item stays `PENDING`

#### Scenario: Object does not match declaration
- **WHEN** the owner confirms a media item whose stored object has a different content type or exceeds 20 MB
- **THEN** the response is 422, the stored object is deleted and the media item stays `PENDING`

#### Scenario: Repeated confirmation
- **WHEN** the owner confirms a media item that is already `UPLOADED`
- **THEN** the response is 200 with the same media and nothing changes

### Requirement: Media ownership
Media items SHALL be usable only by the user who requested them. Confirming, attaching or otherwise referencing media owned by another user, or media that does not exist, SHALL fail with 404 so media ids of other users cannot be probed.

#### Scenario: Other user's media
- **WHEN** a user confirms a media id created by another user
- **THEN** the response is 404 and the media item is unchanged

### Requirement: Public delivery of uploaded media
The public URL of an `UPLOADED` media item SHALL serve the original image bytes with their content type and long-lived cache headers through the image domain, and API responses SHALL expose media URLs only for `UPLOADED` media.

#### Scenario: Uploaded image served
- **WHEN** anyone requests the public URL of an `UPLOADED` media item
- **THEN** the image is returned with its original content type and a cache header allowing long-term caching

#### Scenario: Pending media has no URL
- **WHEN** a media item is still `PENDING`
- **THEN** no API response exposes a public URL for it

### Requirement: Cleanup of unattached media
The system SHALL delete, from storage and from the database, every media item that is not attached to a post or avatar and has been unattached for more than 24 hours, whether `PENDING` or `UPLOADED`. Cleanup SHALL run at least hourly in the background worker and SHALL never delete attached media.

#### Scenario: Orphan upload removed
- **WHEN** an `UPLOADED` media item was never attached and was created 25 hours ago
- **THEN** after the next cleanup run its object and record no longer exist

#### Scenario: Recent upload kept
- **WHEN** a media item was created 2 hours ago and is not attached
- **THEN** the cleanup run keeps it

#### Scenario: Attached media kept
- **WHEN** a media item created 3 days ago is attached to a post or is a current avatar
- **THEN** the cleanup run keeps it
