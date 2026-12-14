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

Until `follows` and `posts` exist, nothing increments a counter, so every counter must be 0:

```sql
-- Drift check: rows whose stored counters disagree with their sources.
SELECT id, username, post_count, follower_count, following_count
FROM users
WHERE post_count <> 0 OR follower_count <> 0 OR following_count <> 0;
```

`add-follow-graph` replaces the follower and following parts of this check with recounts from
`follows`, and `add-photo-posts` the post part with a recount from `posts`, in this shape:

```sql
-- Repair (run in a maintenance window; it locks every user row it updates).
UPDATE users u
SET follower_count = s.followers
FROM (SELECT u2.id, count(f.follower_id) AS followers
      FROM users u2 LEFT JOIN follows f ON f.followee_id = u2.id
      GROUP BY u2.id) s
WHERE s.id = u.id AND u.follower_count <> s.followers;
```

Run the check locally with:

```sh
docker compose -f deploy/compose.dev.yaml exec -T postgres psql -U insta -d insta -c "<query>"
```
