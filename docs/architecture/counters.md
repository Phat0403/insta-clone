# Stored counters

Profiles show posts, followers and following counts. They are columns on `users` so a profile read
is a single-row lookup instead of a `COUNT(*)` over a table that can hold millions of rows for a
popular account.

## Contract

| Column | Source of truth | Updated by | Rule |
|---|---|---|---|
| `users.post_count` | rows in `posts` by the user | `add-photo-posts` | +1 / −1 in the same transaction that inserts / deletes the post |
| `users.follower_count` | rows in `follows` with `followee_id` = user | `add-follow-graph` | +1 / −1 only when a follow row is actually inserted / deleted |
| `users.following_count` | rows in `follows` with `follower_id` = user | `add-follow-graph` | same transaction as the follow row |

- Counters change only together with the row they count, in the same database transaction, and
  only when that row really changed (an idempotent repeat changes nothing).
- Every counter has a `CHECK (... >= 0)` constraint, so a decrement bug fails loudly instead of
  showing a negative count.
- A change that adds a counted table adds its recount below and a test that the counter matches
  after create, repeat and delete.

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
