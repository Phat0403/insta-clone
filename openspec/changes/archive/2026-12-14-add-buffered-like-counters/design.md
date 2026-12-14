# Design

## Context

- `add-post-likes` (Tier 1): `likes(post_id, user_id, created_at)` with a unique key, `posts.like_count` updated in the same transaction as the insert/delete; like/unlike are idempotent; liked-by-me comes from the likes table; feed hydration reads `like_count` from post rows in batch.
- Design target ~930 likes/s peak, skewed to a few popular posts -> row-lock contention on `posts` rows on a shared-core Cloud SQL instance.
- Valkey content must be safe to lose. The worker can run more than one instance during deploys.

## Goals / Non-Goals

**Goals:**
- No `posts` row update in the like request path.
- Displayed count converges within 10 s; liked state is immediate.
- Any buffer loss or flush crash is repaired from the likes table within 15 minutes, automatically.

**Non-Goals:**
- Exactly-once application of buffered deltas (drift is repaired by reconciliation instead).
- Real-time counts pushed to clients.
- Buffering other counters (comments, followers); they stay synchronous.

## Decisions

### D1. Write path: durable like row, then buffered delta
- Like: `INSERT ... ON CONFLICT DO NOTHING`; only if a row was inserted, after commit run a Lua script: `HINCRBY likes:pending {postId} 1` and `ZADD likes:touched {nowMs} {postId}`. Unlike mirrors it with -1 only if a row was deleted. Idempotent requests therefore never change the count twice.
- Liked state is read from the likes table, so it is correct on the next read (spec: Like count).
- Fallback: if the Valkey call fails, run `UPDATE posts SET like_count = like_count +/- 1` synchronously (Tier 1 behavior) and increment `likes_buffer_fallback_total` (spec: Likes available without the buffer).
- Alternative: write the delta before commit. Rejected: a rollback would leave a phantom delta.

### D2. Periodic flush with an atomic swap
- Worker job every 5 s (`app.likes.flush-interval`), single runner via `pg_try_advisory_lock`: `RENAME likes:pending likes:flushing` (atomic; new deltas go to a fresh hash), `HGETALL likes:flushing`, apply all non-zero deltas in one transaction with a batched `UPDATE posts p SET like_count = p.like_count + d.delta FROM (VALUES ...) d(id, delta) WHERE p.id = d.id`, then `DEL likes:flushing`. A leftover `likes:flushing` at start of a run (previous crash) is processed first.
- Bound: 5 s interval + flush duration (one statement, ms at demo scale) < 10 s. Histogram `likes_flush_duration_seconds`, gauge `likes_pending_posts`, and `likes_flush_age_seconds` (time since last successful flush) expose it.
- Alternative: per-post keys with `GETDEL`. Rejected: many round trips and per-key races; one hash swap is atomic and simple. Alternative: mark dirty and recompute `count(*)` on every flush. Rejected as the main path: cost proportional to total likes of hot posts every 5 s; kept for reconciliation only.

### D3. Crash and loss handling via reconciliation
- Failure modes: (a) worker crash after `UPDATE` commit but before `DEL` -> deltas applied twice on retry; (b) Valkey restart/eviction -> pending deltas lost; (c) Valkey call failed after like commit and the fallback also failed -> one missed delta.
- Incremental reconciliation every 10 minutes (same advisory lock): for posts in `likes:touched` with last touch between 20 and 1 minute ago and not present in `likes:pending`, set `like_count = (SELECT count(*) FROM likes WHERE post_id = p.id)` where it differs; trim older entries from `likes:touched`. The 1-minute guard keeps it away from deltas still in flight. Covers (a) and (c).
- Loss detection: the worker writes `likes:epoch` (random value) on start and remembers it; if a flush finds it missing or different, Valkey lost data (b) -> run full reconciliation: keyset batches over `likes` grouped by `post_id` plus posts with `like_count > 0` and no likes, fixing mismatches. The worker also runs full reconciliation once at startup. At demo scale (~millions of likes) this takes minutes, within the 15-minute bound.
- Metric `likes_reconciled_total{mode=incremental|full}` and span `likes.reconcile` (attribute `corrected`); a non-zero rate during normal operation signals a bug.

### D4. Read path unchanged
- Counts are read from `posts.like_count` exactly as in Tier 1 (single source for API and feed hydration). Adding pending deltas at read time was rejected: it doubles read work and races with the swap, for a staleness we already accept.
- Web keeps its optimistic like toggle (count +/- 1 locally, reconciled by the next fetch), so the liker never sees the delay.

## Implementation notes

- D2: `DEL likes:flushing` runs inside the flush transaction that holds the advisory lock (transaction-scoped), before the commit. Deleting after the commit would release the lock first and let a second worker apply the same deltas; with this order a failed commit loses the deltas instead, which incremental reconciliation repairs (the posts are in `likes:touched`). Deltas never take a count below 0 (`GREATEST(..., 0)`), so a double apply cannot make the flush fail on the check constraint.
- D1: the like response's count is `like_count + pending delta + this request's change`, read in the like transaction, because the web writes the response's count into its cache; without it the liker's count would jump back until the flush. The synchronous fallback runs in its own transaction (`REQUIRES_NEW`): in an after-commit callback the committed transaction's connection is still bound.
- D3: the epoch is created with `SET NX` and a missing epoch is the loss signal (first run included); the flush that sees it drops what is left of the buffer and then recounts every post, so the counts end at the source of truth. Startup full reconciliation runs 30 s after the worker is ready (`app.likes.startup-reconcile-delay`).
- Spec: `Concurrent likes are counted exactly` is also MODIFIED (its "Parallel likes" count holds within 10 s, not as soon as the requests complete).
- Api integration tests run with `app.likes.buffered=false` (no worker there); `LikeBufferIT` covers the buffered path.

## Risks / Trade-offs

- [Count visibly lags for other viewers up to 10 s] -> Accepted product trade-off, stated in the spec; optimistic UI hides it for the liker.
- [Transient over/under count after a crash] -> Bounded to 15 minutes by reconciliation; counted by metric.
- [Flush stops (worker down)] -> Counts freeze while liked state stays correct; `likes_flush_age_seconds` alert threshold added to the dashboard (alerting formalized in `add-slo-alerts`); pending deltas are applied when the worker returns.
- [Full reconciliation load on Postgres] -> Keyset batches with a short pause between them; runs only at startup or after detected loss.

## Migration Plan

- No schema change. Deploy worker (flush + reconciliation) before api, so buffered deltas are always flushed. Then deploy api with the buffered write path (`app.likes.buffered=true`).
- Rollback: set `app.likes.buffered=false` (synchronous counter again); the worker drains any remaining `likes:pending`, and the next full reconciliation removes drift.
