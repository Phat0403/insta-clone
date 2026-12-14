# media-processing Specification

## Purpose

Turn uploaded post images into safe, metadata-free, size-capped web variants in the background, drive each post from PROCESSING to PUBLISHED or FAILED based on the outcome, and deliver the variants to clients responsively without layout shift.

## Requirements

### Requirement: Processing scheduled with post creation
Creating a post SHALL schedule processing of all its media atomically with the post creation; a post whose creation fails SHALL leave no scheduled processing.

#### Scenario: Post creation schedules processing
- **WHEN** a user creates a post with three uploaded images
- **THEN** processing for those three images is scheduled and the post is PROCESSING

### Requirement: Real content type validation
Processing SHALL determine each image's type from its content bytes, accept only JPEG, PNG and WebP, and reject any file whose content is not one of these regardless of its declared content type or file name.

#### Scenario: Renamed non-image rejected
- **WHEN** a post's media file declared as image/jpeg actually contains a PDF
- **THEN** that media is rejected as an unsupported type and the post transitions to FAILED

#### Scenario: Declared type ignored
- **WHEN** a media file declared as image/png actually contains a valid JPEG
- **THEN** it is processed as a JPEG and the post can transition to PUBLISHED

### Requirement: Decompression bomb protection
Processing SHALL read image dimensions from the header and reject images larger than 40 megapixels before decoding the pixel data.

#### Scenario: Oversized image rejected
- **WHEN** a media file is a small compressed image whose header declares 20,000 x 20,000 pixels
- **THEN** it is rejected as too large without decoding the full image and the post transitions to FAILED

### Requirement: Auto-orientation
Processing SHALL apply the orientation recorded in the image metadata to the pixels, so every output is displayed upright without relying on metadata.

#### Scenario: Rotated phone photo
- **WHEN** a JPEG stored as 4000 x 3000 pixels carries an orientation tag of 90 degrees
- **THEN** the outputs are portrait (height greater than width) and the stored dimensions are portrait

### Requirement: Metadata removal
No processed output SHALL contain EXIF, XMP, IPTC or other embedded metadata, including GPS location.

#### Scenario: GPS stripped
- **WHEN** an uploaded JPEG contains GPS coordinates in its EXIF data
- **THEN** none of the published outputs contain any EXIF, XMP or IPTC data

### Requirement: Capped master and WebP variants
Processing SHALL produce a master no larger than 1440 px on the long edge and WebP variants 1080, 640 and 320 px wide, and SHALL never upscale: variants wider than the oriented source are not produced.

#### Scenario: Large photo
- **WHEN** a 4000 x 3000 photo is processed
- **THEN** the master is 1440 x 1080 and WebP variants exist at widths 1080, 640 and 320

#### Scenario: Small photo
- **WHEN** a 700 x 500 photo is processed
- **THEN** the master is 700 x 500, WebP variants exist at widths 640 and 320, and no 1080 variant exists

### Requirement: Stored dimensions and blurhash
For each processed image the system SHALL store and return the oriented width and height and a blurhash string representing the image.

#### Scenario: Media metadata returned
- **WHEN** a client fetches a published post
- **THEN** each media item includes width, height, a blurhash and the URL and width of every available variant

### Requirement: Retry-safe deterministic outputs
Output object keys SHALL be derived from the original content and the processing settings, so that processing the same image again, including after a retry or crash, writes to the same keys and never leaves duplicate objects.

#### Scenario: Processing repeated
- **WHEN** processing of a post is executed twice
- **THEN** the set of output objects in storage and the stored media data are the same as after one execution

### Requirement: Immutable caching of outputs
Every processed output SHALL be served with a long-lived immutable cache policy of at least one year and the correct image content type.

#### Scenario: Cache headers
- **WHEN** a client requests a variant URL
- **THEN** the response has content type image/webp (or the master's type) and a cache control header containing max-age of at least 31536000 and immutable

### Requirement: Processing outcome drives post state
A post SHALL transition to PUBLISHED when all its media are processed, and to FAILED when any media is rejected or processing keeps failing after all retries. Temporary failures (for example storage unavailable) SHALL be retried before failing the post.

#### Scenario: All media processed
- **WHEN** every image of a PROCESSING post is processed successfully
- **THEN** the post becomes PUBLISHED

#### Scenario: One image rejected
- **WHEN** one image of a three-image post is rejected
- **THEN** the post becomes FAILED with a reason the author can see, and it never becomes PUBLISHED

#### Scenario: Temporary storage outage
- **WHEN** object storage is unavailable during the first processing attempt and available on a later attempt
- **THEN** the post becomes PUBLISHED without user action

### Requirement: Publication triggers downstream work once
Downstream post-publication work SHALL be triggered exactly once per post and only after the post becomes PUBLISHED; FAILED or deleted posts SHALL never trigger it.

#### Scenario: Published post triggers once
- **WHEN** processing of a post is executed twice and the post becomes PUBLISHED
- **THEN** post-publication work is triggered for that post exactly once

#### Scenario: Failed post does not trigger
- **WHEN** a post becomes FAILED
- **THEN** no post-publication work is triggered for it

### Requirement: Originals kept private and removed
Uploaded originals SHALL NOT be publicly retrievable, and an original SHALL be deleted from storage once no unprocessed media references it.

#### Scenario: Original not public
- **WHEN** anyone requests the original object of a new upload without a presigned URL
- **THEN** the request is denied

#### Scenario: Original deleted after processing
- **WHEN** a post's media is processed and no other unprocessed media references the same original
- **THEN** the original object no longer exists in storage

### Requirement: Deleting a post during processing
Deleting a PROCESSING post SHALL succeed; pending processing for it SHALL finish without publishing it, and its outputs SHALL be removed unless other media share them.

#### Scenario: Delete while processing
- **WHEN** an author deletes a post while it is PROCESSING and the processing job then runs
- **THEN** the post never becomes visible, no post-publication work is triggered, and no outputs for it remain unless shared with another post

### Requirement: Processing state shown to the author
The web client SHALL show the author's PROCESSING posts with a processing indicator and update them to the published view without a manual reload, and SHALL show FAILED posts with a failure message and a delete action.

#### Scenario: Processing becomes published
- **WHEN** the author views their new post while it is PROCESSING and it then becomes PUBLISHED
- **THEN** the processing indicator is replaced by the published images within a few seconds without reloading the page

#### Scenario: Failed post shown to author
- **WHEN** the author views a FAILED post
- **THEN** a failure message and a delete action are shown instead of the images

### Requirement: Responsive image delivery
The web client SHALL render post images with a source set of the available variants so the browser downloads a variant suited to the displayed size and pixel density, never the original upload.

#### Scenario: Phone viewport
- **WHEN** a feed page is shown on a 390 px wide viewport at pixel density 2
- **THEN** the browser loads a variant no wider than 1080 px for each image and no original upload is requested

### Requirement: Placeholder without layout shift
The web client SHALL reserve each image's box from its stored aspect ratio before the image loads and SHALL show the blurhash placeholder in that box until the image is displayed.

#### Scenario: No layout shift while loading
- **WHEN** a feed page renders and its images load afterwards
- **THEN** a blurred placeholder fills each image box until load and the images cause no layout shift

### Requirement: Backfill of existing media
The system SHALL process media created before this capability existed without hiding posts that are already published, and published posts SHALL be served from variants once their media is processed.

#### Scenario: Backfill keeps posts visible
- **WHEN** the backfill runs over posts that were published before media processing existed
- **THEN** those posts stay visible throughout, and after their media are processed clients receive variants, width, height and blurhash for them
