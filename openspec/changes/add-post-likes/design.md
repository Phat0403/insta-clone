# Design

## Context

See proposal.md for motivation. `add-photo-posts` provides `posts` (hard delete with cascades), the `PostView`
representation and a batch `PostHydrator` that accepts extra batch loaders. The plan fixes Tier 1 like counts as a
synchronous counter column; Tier 2 (`add-buffered-like-counters`) buffers increments in Valkey. Counters live on rows.

## Goals / Non-Goals

**Goals:**
- Exact counts under concurrency with a single round trip per like.
- `likeCount` and `likedByMe` on every post representation at constant query cost per page.
- A clear baseline for the hot-row contention problem that Tier 2 measures and fixes.

**Non-Goals:**
- List of users who liked a post, like notifications, double-tap-to-like gesture on images (button only), comment likes.
- Rate limiting likes (not in the plan's rate-limited operations).

## Decisions

### D1. Data model
`post_likes(post_id fk posts on delete cascade, user_id fk users on delete cascade, created_at, pk(post_id, user_id))`
plus index `(user_id, post_id)` for the liked-by-me batch lookup. `posts.like_count bigint not null default 0`.
*Alternative:* `count(*)` on every read: exact but O(likes) per post and per feed item; rejected by the plan
("counters stored on rows").

### D2. Idempotent write with conditional counter update
Like: `insert into post_likes ... on conflict do nothing`; only if one row was inserted,
`update posts set like_count = like_count + 1 where id = ? returning like_count`. Unlike: `delete ...` and decrement
only when one row was deleted. Both in one transaction; the `update` row lock serializes concurrent likers on the same
post so the counter cannot drift. Both operations start with an existence check (`select 1 from posts where id = ?`)
returning 404; a post deleted between the check and the insert surfaces as an FK violation, also mapped to 404.
*Alternatives:* toggle endpoint (`POST /like` toggles): not idempotent under retries; optimistic version column:
retry storms on popular posts.

### D3. API shape
`PUT /api/v1/posts/{postId}/like` and `DELETE /api/v1/posts/{postId}/like`, both returning
`200 {liked, likeCount}` (likeCount as a number; it is not an id). PUT/DELETE semantics express idempotency and allow
safe client retries.

### D4. Hydration
`PostView` gains `likeCount` (from the post row, no extra query) and `likedByMe` (one query per page:
`select post_id from post_likes where user_id = ? and post_id = any(?)`). Registered as a batch loader in
`PostHydrator`, so the single post view and later the feed get it for free.

### D5. Web
`LikeButton` uses a TanStack mutation with optimistic update of every cached post that has this id (post page and
infinite feed pages via `setQueriesData`), rolls back on error, and reconciles with the server's `{liked, likeCount}`.
Rapid repeated clicks are safe because the operations are idempotent; the button sends the target state, not a toggle.

### D6. Implementation notes
- The existence check is a plain `SELECT 1`, not `FOR SHARE`: concurrent likers holding share locks and then all asking for the row lock in the counter update would deadlock. A post deleted in between surfaces as an FK violation (like) or an empty `UPDATE ... RETURNING` (unlike), both mapped to 404.
- `PostHydrator.COLUMNS` is the one column list every post query selects; `likeCount` comes from it, `likedByMe` from one `post_likes` query per page (3 queries per page in total).
- The concurrency test calls `LikeService` from 50 threads (users inserted directly) rather than over HTTP, which keeps it about the row lock rather than signup rate limits.
- Web: every click sends the state it wants; a per-button version counter applies only the newest click's server answer or rollback, so a slow earlier response cannot flip the state back.

## Risks / Trade-offs

- [Hot-row contention on a celebrity post serializes likes on one row lock] -> accepted as the Tier 1 baseline; measured
  in M2 load tests and addressed by `add-buffered-like-counters`.
- [Optimistic UI shows a count that differs briefly from the server] -> reconciled with the mutation response.
- [Deleting a user is not supported yet, so cascades on user deletion are untested] -> FK `on delete cascade` keeps it
  correct when account deletion is added.

## Migration Plan

Additive migration (new table, new column with default 0); safe rollback to the previous image.
