# Stored counters

Profiles show posts, followers and following counts. They are columns on `users` so a profile read
is a single-row lookup instead of a `COUNT(*)` over a table that can hold millions of rows for a
popular account.

## Contract

| Column | Source of truth | Updated by | Rule |
|---|---|---|---|
| `users.post_count` | PUBLISHED rows in `posts` by the user | `add-photo-posts`, `add-media-processing-pipeline` | +1 in the publish transaction, −1 when a published post is deleted |
| `users.follower_count` | rows in `follows` with `followee_id` = user | `add-follow-graph` | +1 / −1 only when a follow row is actually inserted / deleted |
| `users.following_count` | rows in `follows` with `follower_id` = user | `add-follow-graph` | same transaction as the follow row |

- Counters change only together with the row they count, in the same database transaction, and
  only when that row really changed (an idempotent repeat changes nothing).
- Every counter has a `CHECK (... >= 0)` constraint, so a decrement bug fails loudly instead of
  showing a negative count.
- A change that adds a counted table adds its recount below and a test that the counter matches
  after create, repeat and delete.

## Like counts (buffered)

`posts.like_count` is the one counter that is not updated with its row: every like would lock a
popular post's row. Like and unlike write or delete the `post_likes` row synchronously (so the
liker's own state is right on the next read), then, after the commit, add +1/−1 to a Valkey hash
`likes:pending` and note the post in `likes:touched`. The response's count already includes the
buffered changes, so the liker sees their like counted.

- **Flush** (worker, every 5 s): in one transaction holding an advisory lock, the hash is renamed to
  `likes:flushing`, all deltas are applied with one `UPDATE ... FROM (VALUES ...)` (never below 0),
  and the hash is deleted before the commit. Other readers see a change within 10 s
  (`likes.flush_age`, `likes.pending_posts`, timer `likes.flush`).
- **Valkey unavailable on a like**: the count is updated in Postgres right away instead
  (`likes.buffer.fallback`), so likes never fail because of the buffer.
- **Incremental reconciliation** (every 10 min): posts touched between 20 and 1 minute ago with
  nothing pending are recounted from `post_likes`. That repairs a lost delta (a commit that failed
  after the hash was deleted) or a double apply.
- **Full reconciliation**: every post recounted in batches of 5,000 ids, 30 s after the worker
  starts and whenever a flush finds `likes:epoch` missing (Valkey lost its data; the remaining
  buffer is dropped first). Corrections are counted in `likes.reconciled{mode}`: a non-zero rate in
  normal operation means a bug.
- **Rollback**: `app.likes.buffered=false` on the api updates the count in the like transaction
  again; the worker drains what is left. Operations: `docs/runbooks/likes.md`.

Comment counts and the user counters above stay synchronous.

## Drift check and repair

The counters are derived data; the source tables win. If a bug lets them drift, recompute.

```sql
-- Drift check: users whose stored counters disagree with their sources.
SELECT u.id, u.username,
       u.follower_count,  (SELECT count(*) FROM follows f WHERE f.followee_id = u.id) AS actual_followers,
       u.following_count, (SELECT count(*) FROM follows f WHERE f.follower_id = u.id) AS actual_following,
       u.post_count,      (SELECT count(*) FROM posts p WHERE p.author_id = u.id) AS actual_posts
FROM users u
WHERE u.follower_count  <> (SELECT count(*) FROM follows f WHERE f.followee_id = u.id)
   OR u.following_count <> (SELECT count(*) FROM follows f WHERE f.follower_id = u.id)
   OR u.post_count      <> (SELECT count(*) FROM posts p WHERE p.author_id = u.id);
```

```sql
-- Repair the post counter (same caveat as below).
UPDATE users u
SET post_count = (SELECT count(*) FROM posts p WHERE p.author_id = u.id)
WHERE u.post_count <> (SELECT count(*) FROM posts p WHERE p.author_id = u.id);
```

```sql
-- Repair follow counters (run in a maintenance window: it locks every user row it updates).
UPDATE users u
SET follower_count  = (SELECT count(*) FROM follows f WHERE f.followee_id = u.id),
    following_count = (SELECT count(*) FROM follows f WHERE f.follower_id = u.id)
WHERE u.follower_count  <> (SELECT count(*) FROM follows f WHERE f.followee_id = u.id)
   OR u.following_count <> (SELECT count(*) FROM follows f WHERE f.follower_id = u.id);
```

`FollowIT` runs the same check after its concurrency tests (10 parallel duplicate follows, mutual
parallel follows, 40 interleaved follows and unfollows) and expects zero drifted rows.

Run the check locally with:

```sh
docker compose -f deploy/compose.dev.yaml exec -T postgres psql -U insta -d insta -c "<query>"
```
