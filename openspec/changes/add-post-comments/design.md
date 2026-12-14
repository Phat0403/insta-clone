# Design

## Context

See proposal.md for motivation. `add-photo-posts` provides hard-deleted `posts`, the `PostView` + `PostHydrator`
(extensible with batch loaders), the versioned opaque TSID cursor helper, and the `/p/:postId` page. All non-auth
endpoints require Bearer auth; errors are problem+json; counters live on rows.

## Goals / Non-Goals

**Goals:**
- Exact comment counts with no extra query on post reads.
- Newest-first pagination that is a single index range scan.
- A moderation rule simple enough to test: comment author or post author may delete.

**Non-Goals:**
- Replies/threads, comment likes, mentions/hashtags, editing comments, notifications, comment rate limiting, spam
  filtering, comment previews inside feed items.

## Decisions

### D1. Data model
`comments(id bigint pk, post_id fk posts on delete cascade, author_id fk users, text text not null,
created_at)` with index `(post_id, id desc)`. `posts.comment_count bigint not null default 0`. The 500-character rule
is enforced in code by code point count after `strip()`, plus a DB `check (char_length(text) between 1 and 500)` as a
safety net (Postgres counts characters, not bytes).
*Alternative:* threaded `parent_id`: out of scope (plan: comments flat).

### D2. Who may delete (decision not fixed by the plan)
The comment author OR the post author may delete, matching Instagram and giving post owners basic moderation.
Everyone else gets 403 (not 404: comments are public, so hiding existence adds nothing). Implemented as one query
joining the comment to its post's `author_id`.
*Alternative:* comment author only: leaves post owners without any way to remove abuse on their posts.

### D3. Count maintenance
Insert/delete comment and `update posts set comment_count = comment_count +/- 1 where id = ?` in the same transaction.
The add path first checks the post exists (404); an FK violation from a concurrent post delete also maps to 404.
Post deletion cascades comments; the counter disappears with the post row.

### D4. Ordering and cursor
Newest first by `id desc` (TSID); cursor reuses the posts' versioned opaque cursor helper with the last comment id.
Listing hydrates comment authors in one batch query (no N+1). Text is trimmed on write and stored as trimmed.

### D5. API
`POST /api/v1/posts/{postId}/comments {text}` -> 201 comment; `GET /api/v1/posts/{postId}/comments?cursor&limit` ->
`{items, nextCursor}`; `DELETE /api/v1/comments/{commentId}` -> 204. `PostView` gains `commentCount` read from the
post row (no extra query).

### D6. Web
Comments section on `/p/:postId`: form (textarea, live 500 counter, disabled when blank), list via
`useInfiniteQuery` with a "Load more comments" button, new comment prepended on success and `commentCount` updated in
the cached post, delete menu shown when the viewer is the comment author or the post author (server stays the
authority). Text rendered as plain text with preserved line breaks (`white-space: pre-line`), never as HTML.

### D7. Implementation notes
- Authors of posts and comments share one representation (`UserSummary`, previously `PostAuthor`) and one batch loader (`UserSummaryLoader`).
- TSID-ordered lists build their cursor with `KeysetCursor.ofTsid(id)` (grid and comments).
- Delete locks the comment row (`FOR UPDATE OF c`) so a concurrent second delete gets 404 instead of decrementing `comment_count` twice.
- Trimming uses Java `strip()` (Unicode whitespace); the web counter counts the trimmed text in code points, like the server.
- Web: the delete control is a trash icon per comment (no menu), labelled with the comment author's name; E2E API helpers are shared in `web/e2e/support.ts`.

## Risks / Trade-offs

- [Newest-first is unusual for reading a conversation] -> chosen by the plan for consistency with all other lists; UI
  can reverse a page locally later without API changes.
- [Comment spam] -> no rate limit in Tier 1; post authors can delete; revisit if the demo is abused.
- [Hot-row contention on `comment_count` for viral posts] -> far less frequent than likes; same mitigation path as
  `add-buffered-like-counters` if measurements show it.

## Migration Plan

Additive migration (new table, new column with default 0); safe rollback to the previous image.
