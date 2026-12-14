# Design

## Context

See proposal.md for motivation and specs/follow-graph/spec.md for behavior. `add-user-profile` created `users.follower_count` / `following_count` (`int not null default 0`, `CHECK >= 0`) and `GET /api/v1/users/{username}` returning `ProfileResponse`. Plan constraints: counters stored on rows, cursor pagination everywhere (opaque cursor, default 20, max 50), TSID ids as strings, all accounts public, Postgres is the source of truth (Valkey timelines in Tier 2 derive from it). Design target: avg 200 follows per user, a few celebrities with 10k-50k followers in the synthetic dataset.

## Goals / Non-Goals

**Goals:**
- Exact counters under concurrency with no deadlocks.
- Index-only-friendly access paths for the three hot queries: "whom do I follow" (feed), "who follows X" (lists, fan-out in Tier 2) and "does viewer follow these ids" (batch follow state).

**Non-Goals:**
- Private accounts, follow requests, blocking, mutes, "follows you" badges, suggested users.
- Feed side effects of follow/unfollow (timeline backfill and unfollow filtering belong to `add-fanout-timelines`; no outbox event is written yet).
- Rate limiting follow actions (not in the plan; revisit if abused).
- Avatars in list entries (added to user summaries only if a later change asks).

## Decisions

### D1. Table
`follows(follower_id bigint not null references users, followee_id bigint not null references users, created_at timestamptz not null default now(), primary key (follower_id, followee_id), check (follower_id <> followee_id))`, plus indexes `(followee_id, created_at desc, follower_id)` for the followers list and `(follower_id, created_at desc, followee_id)` for the following list. The PK serves "whom do I follow" and the batch follow-state lookup. No surrogate id: the pair is the identity and keeps the table small (synthetic dataset ~20M rows).
*Alternative:* TSID surrogate id + unique pair. Rejected: extra 8 bytes/row and an extra index with no consumer.

### D2. Follow / unfollow transaction with lock ordering
Endpoints `PUT /api/v1/users/{username}/follow` and `DELETE /api/v1/users/{username}/follow` (PUT/DELETE express idempotency), both responding `200 { following: boolean, followerCount: number }`.
Follow, in one transaction (JdbcClient):
1. Resolve target id (404 if unknown; 400 `/problems/cannot-follow-self` if it equals the viewer).
2. `SELECT id FROM users WHERE id IN (:viewer, :target) ORDER BY id FOR UPDATE` — always lock the two user rows in ascending id order, so mutual concurrent follows cannot deadlock.
3. `INSERT INTO follows ... ON CONFLICT DO NOTHING`; if 1 row inserted, `UPDATE users SET following_count = following_count + 1 WHERE id = :viewer` and `... follower_count + 1 WHERE id = :target`.
4. Return the target's `follower_count`.
Unfollow mirrors it with `DELETE ... ` and decrements only if a row was deleted. Because counters only change when a row is actually inserted/deleted inside the same transaction, duplicates and retries cannot double count. Self-follow is also blocked by the `CHECK` as a last line of defense.
*Alternative:* `UPDATE ... SET follower_count = (SELECT count(*) ...)`. Rejected: O(followers) per follow for celebrities. *Alternative:* counters in Valkey. Rejected for Tier 1 (plan: synchronous counter columns; buffering is a Tier 2 topic for likes only).

### D3. Lists and cursor
`GET /api/v1/users/{username}/followers|following?cursor=&limit=` -> `{ items: [{ id, username, displayName, followedByMe }], nextCursor: string|null }`. Keyset query on `(created_at, other_user_id) < (:t, :id)` ordered `created_at desc, other_user_id desc`, fetching `limit + 1` rows to detect a next page, joined to `users` for username/display name. Cursor = base64url of `{"t": <epoch micros>, "id": "<user id>"}`; decoding failures or wrong shape -> 400 `/problems/invalid-cursor`. Cursor codec lives in `common` so every later list (posts grid, comments, feed) reuses it.
*Alternative:* offset pagination. Rejected by the plan (and unstable when rows are inserted).

### D4. Viewer follow state without N+1
For a page of N users: one query `SELECT followee_id FROM follows WHERE follower_id = :viewer AND followee_id = ANY(:ids)`, merged in memory. The profile endpoint gains `followedByMe` via a single `EXISTS` on the PK (false for self). This is a small, additive change to the `user-profile` response (new field, no requirement change there).

### D5. Web
`FollowButton` uses a TanStack Query mutation with optimistic update of `['profile', username]` (`followedByMe`, `followerCount`) and rollback on error, then reconciles with the server's `followerCount`. Also invalidates the viewer's own profile (following count) and list queries. Lists use `useInfiniteQuery` with an `IntersectionObserver` sentinel. Profile counts become links to `/:username/followers` and `/:username/following`.

### D6. Implementation notes
- Cursor: `KeysetCursor(sortKey, id)` in `common`, encoded as base64url of `v1:<sortKey>:<id>` instead of JSON (same information, shorter, versioned). Follow lists use epoch microseconds of `follows.created_at` as the sort key; posts and the feed will use the TSID timestamp. Anything that does not decode to that exact shape is `/problems/invalid-cursor`; a well-formed but edited cursor only moves the position, which is harmless for public data. Page size errors are `/problems/invalid-page-size`.
- Unfollowing yourself returns 200 `{following: false}` (nothing to undo) instead of an error; following yourself is the 400.
- The constant-queries check uses a test-only `datasource-proxy` wrapper (`SqlStatementCounter`) and asserts a 2-row page and a 20-row page cost the same number of statements (at most 4: target lookup, page, follow state).
- Web: the profile follow button updates the cached profile optimistically and rolls back on error; list rows keep their own optimistic state (there is no per-row cache entry). Both invalidate the viewer's own profile (following count) and all follow lists afterwards. Counts use singular labels for 1 ("1 follower").

## Risks / Trade-offs

- [Hot `users` row for celebrities: every follow locks the followee row] -> Serializes only follows to the same account; at plan rates (a few follows/s per celebrity) fine. Measured with synthetic data in M2; buffering counters would be a later, number-driven change.
- [Counter drift from manual DB edits or bugs] -> Drift-repair query from `docs/architecture/counters.md` (added by `add-user-profile`) extended with follow counts; integration tests assert counters against `COUNT(*)`.
- [Cursor exposes timestamps] -> Acceptable: follow times are not sensitive here; cursor is still treated as opaque by clients.

## Migration Plan

Additive migration creating `follows` and its indexes on an empty table. Rollback = previous image; table unused.
