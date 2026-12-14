# Design

## Context

- `add-fanout-timelines` stores per-user timelines `tl:{u}` (Valkey sorted set, member = post id, score = creation ms from the id, cap 300, 30-day TTL), fans out in the `post.published` job handler (span `feed.fanout`), filters by current follow set at hydration, and falls back to the naive Postgres query for pages older than the timeline. Total order everywhere: (score desc, id desc); cursor = (score, post_id).
- `add-follow-graph` keeps `users.follower_count` on the row.
- Synthetic dataset has a few authors with 10k-50k followers.

## Goals / Non-Goals

**Goals:**
- Per-post write cost bounded by the threshold (<= 10,000 timeline writes per post by default).
- Feed read stays one timeline read + a small number of pull-author reads + one hydration query.
- No lost or duplicated posts when an author changes classification.

**Non-Goals:**
- Automatic threshold tuning; the threshold is a static config value.
- Partial fan-out (e.g. pushing celebrity posts to the most active followers only).

## Decisions

### D1. Classification stored on the user row, applied by a periodic job with hysteresis
- Migration: `users.pull_author boolean not null default false`, partial index `WHERE pull_author`.
- Worker scheduled job every 5 minutes (`app.feed.reclassify-interval`): promote `follower_count >= T AND NOT pull_author`; demote `pull_author AND follower_count < 0.9 * T` (hysteresis prevents flapping). 5-minute interval + job lag satisfies the 10-minute spec bound.
- The follow/unfollow transaction is not touched (no extra write on the hottest social write path).
- Alternative: decide per post from `follower_count` at publish time. Rejected: a downward crossing would leave earlier unpushed posts invisible, since the read path would no longer pull that author. Alternative: evaluate in the follow transaction. Rejected: adds work to every follow and flaps without hysteresis.
- Threshold change (config) is picked up by the next reclassification run after restart; the same promote/demote logic applies.

### D2. Fan-out skip
- The fan-out step of the `post.published` handler reads `pull_author` of the author at handling time. If true: no follower iteration; write the post into the author recent-posts key (D3) and the author's own timeline (read-your-writes still applies); record `feed_fanout_entries_total` = 0 for followers and `feed_fanout_skipped_total{reason=pull_author}`.

### D3. Pull-author recent-posts cache
- Key `ap:{authorId}`: sorted set with the same member/score encoding as timelines, cap 300, no TTL (few keys). Written by the fan-out handler for pull authors; rebuilt from Postgres (`posts WHERE author_id = :a AND status = 'PUBLISHED' ORDER BY id DESC LIMIT 300`; deleted posts are hard-deleted rows) on miss, using the sentinel trick from `add-fanout-timelines` D3.
- Alternative: query Postgres per read. Rejected: one 1M-follower author would put ~all feed reads on the same Postgres query; a shared cached list is read thousands of times per write.

### D4. Pull set per reader
- Query `SELECT followee_id FROM follows f JOIN users u ON u.id = f.followee_id WHERE f.follower_id = :me AND u.pull_author` (uses the partial index; typically 0-20 rows), cached in Valkey `pf:{u}` for 60 s and deleted on follow/unfollow by that user, so a new follow is reflected on the next read (spec: Following a high-follower author).
- Guard: if a reader follows more than 100 pull authors, read their candidate posts with one Postgres query (`author_id = ANY(:ids) AND id < :cursorId ORDER BY id DESC LIMIT :n`) instead of 100+ Valkey reads.

### D5. Merge algorithm and cursor
- For page size `n` and cursor (s, id): read up to `n` candidates strictly after the cursor from `tl:{me}` and from each `ap:{a}` in the pull set (pipelined), k-way merge by (score desc, id desc), dedupe by post id (an upward-crossing author can have the same post in both sources), take `n` after hydration filtering (existing follow/status filter; hard-deleted posts return no row), refill if underfilled (max 3 rounds). Next cursor = (score, id) of the last returned item.
- Correctness argument: every source is read with the same strict "after (s, id)" predicate and the same total order, so the merged sequence is the order-preserving union; a page never skips an item smaller than its last item, and later pages start strictly after it. Posts created after page 1 was fetched have larger scores and are never returned on later pages (they appear on the next refresh), matching the scenario "New posts during paging". Edge case: a post created before page 1 was fetched but published (after media processing) only later keeps its creation-time score; if that score is below page 1's last item it appears once on a later page, otherwise on the next refresh. Never twice, never skipped by the cursor.
- Deep pages past the timeline window use the naive Postgres query, which already covers both push and pull authors.

### D6. Downward crossing (demotion)
- Demotion runs in one transaction: set `pull_author = false` and enqueue `feed.backfill_author {authorId}`. The handler pushes the author's 20 most recent PUBLISHED posts to active followers (keyset batches, insert-if-exists, same as fan-out) and deletes `ap:{a}`. Between the commit and the job finishing (<= freshness bound) older pull posts can be briefly absent from timelines; new posts published after the commit are pushed normally. Posts older than the 20 most recent remain reachable through deep-page fallback.
- Upward crossing needs no backfill: already-pushed posts stay in timelines; dedupe in D5 handles overlap.

### D7. Observability
- Spans `feed.merge` (attributes `pull.authors`, `pull.candidates`, `merge.rounds`), `feed.reclassify`, `feed.backfill_author`.
- Metrics: `feed_pull_authors_per_read` (histogram), `feed_fanout_skipped_total`, `feed_pull_authors` (gauge, count of pull authors), reclassification promote/demote counters.

## Implementation notes

- D3: `ap:{a}` reuses the timeline sorted-set code (`TimelineStore` key-based operations behind `AuthorPostsStore`). Its sentinel doubles as a completeness marker: a set rebuilt from fewer than 300 posts keeps it until it overflows, so an exhausted read of such a set does not limit the merge. Timelines are never treated as complete (follow backfills add only 20 posts).
- D5: the merge takes, per window, only entries at or above the newest last entry among sources that returned a full read or are caches that ran out; an empty cache therefore hands the rest to the naive query. Whatever the caches cannot cover after 3 rounds also continues with the naive query from the last covered position, so pages never come back short with a null cursor. The reader's own PROCESSING/FAILED posts are merged only within the covered range.
- D4: the pull-set query joins `follows` (primary key) with `users.pull_author`; `pf:{u}` is dropped after the follow or unfollow transaction commits (not inside it), so a concurrent read cannot cache the old set again.
- D7: counters are named `feed.reclassify.changes{change=promoted|demoted}` because the observation `feed.reclassify` already owns the timer of that name.
- E2E: the compose stack runs the worker with an `e2e` profile (threshold 3, reclassification every 2 s), like the api's `e2e` profile.

## Risks / Trade-offs

- [Reader follows many pull authors -> slower reads] -> D4 guard switches to one indexed Postgres query; measured with the 2,000-follows user in `measure-feed-and-media`.
- [Demotion window briefly hides older posts] -> Bounded by queue lag (< 30 s SLO); accepted and stated in the spec scenario.
- [Hot key `ap:{a}` for a very popular author] -> Read-only and small (300 members); Valkey handles this rate easily at design load; replicas are out of scope.
- [Threshold too low -> read amplification; too high -> write amplification] -> Configurable; fan-out and merge metrics expose both sides.

## Migration Plan

- Expand-only migration (new column with default). Deploy worker + api; the first reclassification run promotes existing high-follower authors. Their posts already in timelines stay valid.
- Rollback: set threshold to a very large value (next run demotes everyone with backfill) or roll back the image; the column is ignored by the previous version.
