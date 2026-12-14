# Design

## Context

- `add-naive-home-feed` serves the feed with one Postgres query over followees + self, newest first, cursor = (score, post_id), page size 20 (max 50), batch hydration (posts, media URLs, counts, liked-by-me) with no N+1.
- `add-outbox-job-queue` provides a Postgres outbox table claimed with `FOR UPDATE SKIP LOCKED`, exponential backoff, dead state after max attempts, and `traceparent` stored per job and restored by the worker.
- `add-media-processing-pipeline` moves posts PROCESSING -> PUBLISHED | FAILED in the worker's `post.process-media` handler with a conditional update; exactly one `post.published` outbox job is enqueued in that transaction, and its handler records the `posts.upload_to_visible` timer. Job contract (`add-outbox-job-queue`): idempotent handlers, `isLastAttempt()`, max 10 attempts then dead, 5-minute lease.
- Valkey is self-hosted on a 4 GB VM; everything in it must be rebuildable from Postgres or safe to lose.
- Capacity model: ~2 posts/s peak, avg 200 followers -> ~460 timeline inserts/s peak; ~460 feed reads/s peak; 1M users x 300 entries x ~64 B ~= 20 GB if every user had a timeline (hence cap + active users only).

## Goals / Non-Goals

**Goals:**
- Feed read cost independent of follow count for the cached window.
- Correctness never depends on Valkey: any lost, missing or partial timeline is repaired from Postgres.
- Same API contract and cursor format as the naive feed; switchable strategy for measurement and rollback.
- One trace from post creation through media processing, publish and fan-out.

**Non-Goals:**
- Celebrity handling (no follower-count threshold yet; all authors are pushed). Added by `add-celebrity-pull-merge`.
- Ranking; the feed stays reverse-chronological.
- Eager cleanup of timelines on unfollow or delete (done lazily at read time).

## Decisions

### D1. Timeline model: one Valkey sorted set per user
- Key `tl:{userId}`, member = post id (decimal string), score = post creation time in epoch milliseconds taken from the post's time-sortable id. Ordering is therefore identical to the naive feed's `ORDER BY id DESC`, so Postgres rebuild, deep-page fallback and (later) celebrity merge all share one total order: (score desc, id desc).
- Cap 300 entries: every insert is followed by `ZREMRANGEBYRANK tl:{u} 0 -301` in the same Lua script. 300 entries = 15 default pages, far beyond typical scrolling; memory per active user ~20 KB.
- Alternatives: Valkey list (no idempotent insert, no ordering by time when backfilling older posts); Postgres timeline table (durable but 460 inserts/s plus deletes on a shared-core Cloud SQL instance is the bottleneck we are removing).
- Why score = creation time, not publish time: keeps one ordering across all paths and the existing cursor; processing delay is seconds (SLO p95 < 10 s), so the visible difference is negligible.

### D2. Activity = timeline key existence with 30-day TTL
- Every feed read refreshes `EXPIRE tl:{u} 30d` (pipelined with the read). A user with no read for 30 days loses the key automatically.
- Fan-out inserts with a Lua script that does nothing when the key does not exist (`if EXISTS then ZADD + trim end`). Inactive users therefore cost one cheap no-op and use no memory.
- Alternative: `users.last_feed_read_at` column filtered in the follower query. Rejected: extra write on reads (or a throttled write), a migration, and it does not cover eviction; the TTL covers inactivity and loss with one mechanism.
- Valkey `maxmemory-policy volatile-lru` so memory pressure evicts timelines (rebuildable) rather than failing writes.

### D3. Rebuild on read (missing key)
- Read path: if `tl:{u}` does not exist, rebuild: (1) create the key with a sentinel member `~` at score `-inf` so concurrent fan-out inserts are no longer skipped; (2) run the naive query (followees + self, PUBLISHED, newest 300 by id; deleted posts are hard-deleted rows and simply absent); (3) `ZADD` results, trim, set TTL. Set semantics make the union with concurrent fan-out inserts safe. The sentinel is never returned and is trimmed away once the set is full.
- Concurrent rebuilds for one user are harmless (same result, idempotent), so no lock.
- Span `feed.timeline.rebuild`; counter `feed_timeline_rebuild_total{reason=missing}`.

### D4. Fan-out inside the existing `post.published` job
- No new trigger: this change extends the `post.published` handler from `add-media-processing-pipeline`, which is already enqueued exactly once, atomically with the PUBLISHED transition, and carries the `traceparent`. Handler order: fan-out first, then the existing upload-to-visible timer, so a failed fan-out attempt does not record the timer and a retry records it once on success.
- Alternative: chain a separate `feed.fanout` job from `post.published`. Rejected: one more queue hop of latency and a second job whose duplicate enqueue on retry would double the fan-out work; one handler keeps a single retry unit.
- Handler: load the post; skip if it no longer exists (hard-deleted) or is not PUBLISHED. Page followers by keyset (`WHERE followee_id = :author AND follower_id > :last ORDER BY follower_id LIMIT 1000`); for each batch, one pipelined round trip of the insert-if-exists Lua script per follower. The author is always included as a target (see D5).
- Retries restart from the first batch; set semantics (`ZADD` of the same member/score) make repeats no-ops, satisfying duplicate-free delivery. No per-batch checkpoint is stored: at <= 10,000 followers (after `add-celebrity-pull-merge`) a full re-run is ~10 pipelines, far inside the 5-minute lease. After 10 failed attempts the job goes dead (alerted by `add-slo-alerts`); followers still get the post through rebuild-on-read or deep pages, and requeueing the dead job completes delivery. `isLastAttempt()` needs no special handling.
- Alternative: one job per batch (fan-out of jobs). Rejected for now: more rows and coordination for no measured need; revisit if fan-out throughput tests show the single job dominates queue lag.
- Freshness bound 30 s: at design load the work is ~200 Lua calls per post (a few ms per pipeline of 1,000); end-to-end delay is dominated by queue lag, whose SLO is < 30 s (`add-slo-alerts`). The spec bound equals that SLO; expected typical latency is ~1-2 s. Histogram `feed_publish_to_timeline_seconds` (job finish time minus PUBLISHED time) verifies it.

### D5. Own post (read-your-writes)
- Immediately after the PUBLISHED transaction commits, the `post.process-media` handler (after-commit hook added by this change) runs the same insert-if-exists script on `tl:{author}`, so the author does not wait for the `post.published` job to be claimed. If the key is absent, nothing is written and the author's next read rebuilds from Postgres, which already includes the post; creating the key here would hide the author's older posts until a rebuild.
- If this Valkey write fails, the `post.published` fan-out also targets the author, so the post appears within the freshness bound at worst; the rebuild path covers a missing key.

### D6. Read path, hydration filter, deep pages
- Read: `ZREVRANGEBYSCORE` from the cursor score with a small over-fetch (page size x 2), dropping entries equal to the cursor score with id >= cursor id. Hydrate the ids in one query that joins posts with the reader's current follow set: `p.id = ANY(:ids) AND p.status = 'PUBLISHED' AND (p.author_id = :me OR EXISTS (follow me -> author))`. Posts are hard-deleted (`add-photo-posts`: row removed, media/likes/comments cascade), so deleted ids simply find no row. Ids that return no row (unfollowed author, deleted post) are removed from the timeline with `ZREM` asynchronously (lazy cleanup). If the page is underfilled, read the next slice (max 3 iterations) before returning.
- When the cursor goes past the oldest timeline entry (or the set holds fewer than 300 entries because the user simply has fewer posts, the result is the same), the remaining page is served by the naive Postgres query from that cursor. Because both sources use (score, id) order, the boundary has no gaps or duplicates.

### D7. Follow backfill
- `follow` enqueues outbox job `feed.backfill {followerId, followeeId}` in the follow transaction. The handler inserts the followee's 20 most recent PUBLISHED posts with insert-if-exists (if the follower's timeline is absent, the next read rebuilds it, which already includes the followee). Unfollow needs no job (D6 filter).
- Alternative: synchronous Valkey write after commit. Rejected as the primary path because a Valkey failure would silently lose the backfill; the outbox gives retries.

### D8. Strategy switch
- `app.feed.strategy=naive|timeline` (default `timeline` after this change). With `naive`, the publish step still enqueues fan-out (keeps timelines warm) but reads use the naive query. This allows rollback by config and A/B measurement on one build in `measure-feed-and-media`.

### D9. Observability
- Spans: `feed.fanout` (attributes `post.id`, `fanout.followers`, `fanout.batches`, `fanout.written`), child `feed.fanout.batch`; `feed.backfill`; `feed.timeline.read`, `feed.timeline.rebuild`, `feed.hydrate`, `feed.deep_page`.
- Metrics: `feed_fanout_duration_seconds`, `feed_fanout_entries_total`, `feed_timeline_reads_total{result=hit|miss}`, `feed_timeline_rebuild_total`, `feed_lazy_cleanup_total`, `feed_publish_to_timeline_seconds`.

## Implementation notes

- D1: timeline members are zero-padded decimal ids. Valkey orders equal scores lexicographically, and padding makes that numeric order, so `(score desc, id desc)` matches `ORDER BY id DESC` inside one millisecond.
- D3: the rebuild stores published posts only. The author's PROCESSING and FAILED posts are merged in on every read and are not written to followers' timelines, which is what the naive feed already does and what `FeedIT.unpublishedPostsAppearOnlyInTheirAuthorsOwnFeed` locks.
- D6: a page that runs out of timeline entries continues with the naive query from the last returned id. The read spans are `feed.timeline.read`, `feed.timeline.rebuild`, `feed.hydrate` and `feed.deep_page`.
- D4: followers are paged by `(created_at, follower_id)` on the existing `ix_follows_followee_created` index instead of `follower_id` alone, which no index serves (a new index on the 20M-row follows table for an order that does not matter). A follow created while a fan-out runs can be missed by that fan-out; its own `feed.backfill` delivers the followee's recent posts. Each batch is one Lua script over up to 1,000 keys (one round trip, same effect as a pipeline).
- D5: the after-commit own-timeline insert lives in `PostPublisher.publish`, the single publish step, so every publish path (the processing handler, tests) gets it.
- D9: durations come from observations, so their meter names follow the observation names (`feed.fanout`, `feed.backfill`, ...; Prometheus `feed_fanout_seconds`) rather than `feed_fanout_duration_seconds`. `feed.publish_to_timeline` is measured from `published_at` to the end of delivery.

## Risks / Trade-offs

- [Valkey down] -> Feed read falls back to the naive query (catch connection errors in the timeline reader, metric `feed_timeline_fallback_total`); fan-out jobs fail and retry with backoff, then repair via rebuild when Valkey returns.
- [Rebuild stampede after a Valkey restart] -> Each rebuild is one indexed query already proven by the baseline; rebuilds are per user and spread over time as users return. Measured in `measure-feed-and-media`.
- [Race between rebuild query and a concurrent publish] -> Sentinel creation before the query (D3) makes the fan-out see the key and insert; the set union makes order irrelevant.
- [Large follow counts amplify timeline writes] -> Bounded by `add-celebrity-pull-merge` (threshold 10,000); until then the synthetic celebrities (10k-50k followers) are pushed, which is acceptable at demo scale and is the "before" number for that change.
- [Memory growth] -> Cap 300 + 30-day TTL + `volatile-lru`; `used_memory` is on the dashboard.
- [`Home feed content` says "exactly" the posts of current followees; with timelines this holds eventually (within the 30 s freshness bound) and, for a new followee with more than 20 posts newer than the reader's oldest cached entry, the older ones are absent from the cached window until the timeline is next rebuilt (they stay reachable on the followee's profile and in pages older than the window)] -> Accepted trade-off from the agreed feed design (backfill 20); unfollow and deletion remain exact because they are enforced at hydration. Stated in docs/architecture.
- [Clock skew between api and worker] -> Score comes from the post id, generated once; no cross-host clock comparison.

## Migration Plan

- No schema change. Deploy worker first (fan-out jobs start filling timelines of users who already have keys; none exist yet), then api with `strategy=timeline`; first reads rebuild timelines.
- Rollback: set `app.feed.strategy=naive` (no redeploy of the data) or roll back the image; Valkey keys can be flushed at any time.
