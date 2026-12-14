# Runbook: buffered like counts

How it works: [`docs/architecture/counters.md`](../architecture/counters.md#like-counts-buffered).
Worker management port access (SSH tunnel in the cloud, `docker compose exec` locally):
[`docs/runbooks/job-queue.md`](job-queue.md#where-the-controls-are).

## Is it healthy?

- `likes.flush_age` (seconds since the last successful flush) stays under 10. Above that, counts
  are frozen for everyone but the liker: the worker is down or Valkey/Postgres is failing (worker
  log: `like count flush failed`).
- `likes.pending_posts` drops back after each flush; a steadily growing value means flushes fail.
- `likes.reconciled{mode="incremental"}` stays at 0. Corrections mean deltas were lost or applied
  twice; a few after a crash or a Valkey restart are expected.
- `likes.buffer.fallback` rising: the api cannot reach Valkey and updates counts directly.

```sh
docker compose -f deploy/compose.dev.yaml exec worker wget -qO- http://localhost:8081/actuator/metrics/likes.flush_age
```

## Check counts against the source

```sql
SELECT p.id, p.like_count, (SELECT count(*) FROM post_likes l WHERE l.post_id = p.id) AS actual
FROM posts p
WHERE p.like_count <> (SELECT count(*) FROM post_likes l WHERE l.post_id = p.id)
LIMIT 50;
```

Right after likes, rows can differ for up to 10 s (pending deltas). Persistent differences are
repaired by the next reconciliation; to force a full recount now, restart the worker (it recounts
every post 30 s after start) or delete the epoch, which the next flush treats as lost data:

```sh
docker compose -f deploy/compose.dev.yaml exec valkey valkey-cli DEL likes:epoch
```

## Turning buffering off (rollback)

Set `APP_LIKES_BUFFERED=false` on the api and redeploy it. Likes then update `posts.like_count` in
their own transaction (row lock per like, as before). Keep the worker running: it applies what is
still in `likes:pending`, and its reconciliation repairs any drift. Switching back on needs nothing
else.

Losing Valkey entirely is safe: counts stop moving until the worker's next flush notices the
missing epoch and recounts every post from `post_likes`.
