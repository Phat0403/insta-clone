# Design

## Context

See proposal.md for motivation. `add-media-upload` provides `media` rows with `status` and `attached_at/detached_at`,
a conditional attach/detach operation, public URL building, and an hourly orphan cleanup in the worker. IDs are TSIDs
(time-sortable 64-bit, strings in JSON); pagination is cursor-based (default 20, max 50); errors are problem+json.
Later changes extend the post representation (likes, comments), read posts in bulk (feed), and add a
`PROCESSING -> PUBLISHED | FAILED` lifecycle (Tier 2), so the model must leave room for those.

## Goals / Non-Goals

**Goals:**
- Atomic post creation: either the post and all media attachments exist, or nothing changed.
- One post representation and one batch loader reused by the single view, the grid and later the feed (no N+1).
- Grid query that stays index-only-fast for users with many posts.

**Non-Goals:**
- Editing posts or captions, hashtags/mentions parsing, location, alt text, archiving, drafts.
- Changing how the profile exposes the post count (owned by `add-user-profile`); this change only maintains it.
- Visibility controls (all accounts are public).

## Decisions

### D1. Data model
`posts(id bigint pk, author_id fk users, caption text not null default '', created_at timestamptz)`, index
`(author_id, id desc)`. `post_media(post_id fk posts on delete cascade, media_id fk media unique, position smallint,
pk(post_id, position))`. `users.post_count` (created by `add-user-profile`, exposed as the profile's posts count) is
incremented in the create transaction and decremented in the delete transaction (`update users set post_count =
post_count + 1 where id = ?`), keeping it equal to the number of existing posts. Counter columns (`like_count`, `comment_count`) are added by their own changes. A `status`
column is NOT added now; Tier 2 adds it with a default of `PUBLISHED` (expand/contract-safe).
*Alternative:* media id array column on posts: no FK integrity, harder joins in hydration.

### D2. Ordering and cursor by TSID
Post ids are time-sortable, so "newest first" is `order by id desc` and the cursor is the last returned id, encoded as
base64url of `v1:<id>` (opaque, versioned so later changes can change the format and reject old cursors with 400).
Fetch `limit + 1` rows to know whether a next page exists.
*Alternative:* `(created_at, id)` keyset: same result with a wider index; offset pagination is forbidden by the plan.

### D3. Create transaction
Validate shape (1-10 distinct ids, caption <= 2,200 code points via `codePointCount`) -> 400. Then in one transaction:
insert the post, run the conditional attach from `add-media-upload` for each media id (single
`update ... where id = any(?) and owner_id = ? and status = 'UPLOADED' and attached_at is null`), and if the updated
row count differs from the requested count, roll back and classify the failure (404 missing/not owned has priority over
409 pending/attached). Insert `post_media` rows with positions 0..n-1. Caption is stored verbatim (no trimming), and is
always rendered as plain text by the web client (no HTML).

### D4. Hard delete
`DELETE` by a non-author -> 403; otherwise one transaction detaches the post's media (`attached_at = null,
detached_at = now()`), decrements the author's `post_count`, and deletes the post (cascade removes `post_media`, and later likes and comments). Orphan cleanup
deletes the objects ~24 h later, which also gives a window for accidental deletion forensics.
*Alternatives:* soft delete with `deleted_at`: every read must filter it and rows accumulate; Tier 2 timelines filter
missing posts during hydration anyway, so hard delete is the simplest correct choice.

### D5. Post representation and batch hydration
`PostView {id, author {id, username, displayName, avatarUrl}, caption, media [{id, url}], createdAt}`. A
`PostHydrator` takes a list of post rows and loads authors (one `where id = any(?)` query) and media (one query joining
`post_media` and `media` ordered by `post_id, position`) for the whole list, so cost is constant in the page size.
Later changes plug extra batch loaders into it (liked-by-me, counts). Grid items are a slimmer
`{id, thumbnailUrl, mediaCount}` built from one query using the first `post_media` position.

### D6. Authentication
All post endpoints require a bearer token, consistent with `add-user-profile` (every non-auth endpoint requires
Bearer auth) and making "liked by me" always defined. The grid is addressed by username
(`GET /api/v1/users/{username}/posts`), case-insensitive like the profile endpoint.

### D7. Web
Routes: `/create` (file picker, up to 10 images, thumbnail strip with move left/right, caption textarea with live
2,200 counter, sequential uploads via `uploadImage` with per-file progress, publish), `/p/:postId` (carousel with
arrows and dots, author header, caption, delete button for the author with confirm dialog), and the grid on the
profile page `/:username` (3 columns, square `object-cover` thumbnails, carousel icon when `mediaCount > 1`, infinite scroll via
TanStack `useInfiniteQuery` + IntersectionObserver). After publishing, invalidate the author's grid query and
navigate to the post page.

### D8. Implementation notes
- Page size follows the shared `PageSize` rule (1 to 50, otherwise 400) used by the follow lists; the "Page size capped" scenario was changed from clamping to 400 so every list behaves the same.
- The grid cursor is the shared `KeysetCursor` (`v1:<sortKey>:<id>`) with the post TSID's timestamp as sort key; the query only needs `id < :id` because TSID order is time order. The feed changes use the same shape.
- All post and media ids are JSON strings (64-bit TSIDs exceed JavaScript's safe integers).
- The bulk attach lives in `MediaService.attachAll`; it runs after the post insert in the same transaction, so a thrown problem rolls back the post too. Concurrent posts using the same media serialize on the media row lock; the loser's re-checked `attached_at is null` fails and gets 409.
- Delete locks the post row (`FOR UPDATE`) so a concurrent second delete sees 404 instead of decrementing `post_count` twice.
- `GET /api/v1/posts/{id}` with a non-numeric id is 404, like an unknown id.
- Web: the infinite-scroll effect is shared (`useLoadMoreOnScroll`) by the follow lists and the grid; deletion confirms inline (an `alertdialog` region) instead of a modal.

## Risks / Trade-offs

- [Upload succeeded but publish fails, leaving unattached media] -> orphan cleanup removes them after 24 h; the UI keeps
  uploaded media ids so a retry does not re-upload.
- [Media cleanup race: the owner re-attaches detached media to a new post while cleanup runs] -> cleanup re-checks
  `attached_at is null` when deleting the row (see `add-media-upload` D5); re-use of one's own detached media is
  allowed and harmless.
- [Concurrent creates/deletes skew `post_count`] -> increments are relative updates in the same transaction as the
  post insert/delete, so they cannot drift.
- [Large originals in the grid (up to 20 MB each) waste bandwidth] -> accepted Tier 1 baseline, measured in M2 and
  fixed by variants in `add-media-processing-pipeline`.
- [Hard delete loses data permanently] -> confirm dialog in UI; acceptable for a demo.

## Migration Plan

Additive migration (two new tables); rollback to the previous image is safe because nothing old reads them.
