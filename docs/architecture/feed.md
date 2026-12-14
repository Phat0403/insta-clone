# Home feed

`GET /api/v1/feed` returns the reader's own posts and those of everyone they follow, newest first,
20 per page (1 to 50). Two strategies serve it, chosen by `app.feed.strategy`: `timeline` (the
default, [below](#timelines-tier-2-fan-out-on-write)) and `naive`, the Tier 1 query this section
describes, kept for measurement and rollback.

## Naive query (Tier 1: fan-out on read)

The naive strategy is the **intentional baseline**: one query per page, computed when
the feed is read, tuned only with indexes. `add-feed-load-tests` measures it for readers with
about 50, 500 and 2,000 follows, and `measure-feed-and-media` compares it with the Tier 2 hybrid
fan-out (precomputed timelines plus a pull-merge for celebrities). The behaviour contract is
`openspec/specs/home-feed/spec.md`.

## Query

```sql
SELECT p.*
FROM (SELECT f.followee_id AS id FROM follows f WHERE f.follower_id = :me
      UNION ALL SELECT :me) a
CROSS JOIN LATERAL (
    SELECT id, author_id, caption, created_at, like_count, comment_count FROM posts
    WHERE author_id = a.id
      AND id < :after          -- only with a cursor
    ORDER BY id DESC
    LIMIT :fetch) p
ORDER BY p.id DESC
LIMIT :fetch                   -- page size + 1, to know whether there is a next page
```

For each followee (and the reader) it takes at most one page of their newest posts through the
`(author_id, id desc)` index, then keeps the newest page of the union. The work grows linearly
with the number of follows, which is exactly what the load tests should show.

- **Ordering and cursor.** Post ids are TSIDs, so `id desc` is newest first. The cursor is
  `base64url("v1:<ms>:<id>")` where `<ms>` is the id's own timestamp: the same `(score, id)` shape
  the Tier 2 timelines use. A cursor whose timestamp does not match its id is rejected (400); the
  web client then starts again from the newest posts.
- **Paging stays correct while posts change.** A page continues strictly below the last id seen,
  so posts published meanwhile never repeat, and deleted posts are simply gone (hard delete).
- **Constant query count.** Feed query, then authors, media and the reader's likes in one query
  each (`PostHydrator`): 4 queries per page for 1 post or 50.
- **Measured.** Each read is timed as `feed.read` with tag `strategy=naive` (percentile
  histograms on); the timelines will add `strategy=timeline`.

## Why not `author_id IN (followees)`

The design first used the obvious form:

```sql
SELECT ... FROM posts
WHERE author_id IN (SELECT followee_id FROM follows WHERE follower_id = :me UNION ALL SELECT :me)
ORDER BY id DESC LIMIT :fetch
```

Postgres 18 plans it as a nested-loop semi-join: walk all posts newest first and compare each with
every followee until a page is found. For a reader following 2,000 people that is 40 million
comparisons and 4.7 seconds per page. Writing it as a `JOIN` gives the same plan (4.3 s). Keeping
it would have made the baseline look far worse than any reasonable fan-out on read, and the Tier 2
improvement look bigger than it is.

## Plans

Measured on Postgres 18.7 (local compose) with a seeded dataset inside a rolled-back
transaction: 3,000 users with 20 posts each (60,000 posts spread over 30 days), one reader
following 50 users and one following 2,000. Script: see "Reproduce" below.

| Query | Reader follows | Execution time | Shared buffers hit |
|---|---|---|---|
| `LATERAL` (current) | 50 | 1.2 ms | 164 |
| `LATERAL` (current) | 2,000 | 52 ms | 6,372 |
| `IN (followees)` (rejected) | 2,000 | 4,684 ms | 257 |

Current query, reader following 50:

```text
 Limit (actual time=1.042..1.049 rows=21.00 loops=1)
   Buffers: shared hit=164
   ->  Sort (actual time=1.040..1.045 rows=21.00 loops=1)
         Sort Key: posts.id DESC
         Sort Method: top-N heapsort  Memory: 28kB
         Buffers: shared hit=164
         ->  Nested Loop (actual time=0.061..0.701 rows=1020.00 loops=1)
               Buffers: shared hit=164
               ->  Append (actual time=0.038..0.053 rows=51.00 loops=1)
                     Buffers: shared hit=3
                     ->  Bitmap Heap Scan on follows f (actual time=0.037..0.044 rows=50.00 loops=1)
                           Recheck Cond: (follower_id = '1000001'::bigint)
                           Heap Blocks: exact=1
                           Buffers: shared hit=3
                           ->  Bitmap Index Scan on pk_follows (actual time=0.014..0.014 rows=50.00 loops=1)
                                 Index Cond: (follower_id = '1000001'::bigint)
                                 Index Searches: 1
                                 Buffers: shared hit=2
                     ->  Result (actual time=0.001..0.001 rows=1.00 loops=1)
               ->  Limit (actual time=0.003..0.010 rows=20.00 loops=51)
                     Buffers: shared hit=161
                     ->  Index Scan using ix_posts_author_id on posts (actual time=0.003..0.008 rows=20.00 loops=51)
                           Index Cond: (author_id = f.followee_id)
                           Index Searches: 51
                           Buffers: shared hit=161
 Planning:
   Buffers: shared hit=74
 Planning Time: 1.778 ms
 Execution Time: 1.150 ms
```

Current query, reader following 2,000:

```text
 Limit (actual time=51.727..51.735 rows=21.00 loops=1)
   Buffers: shared hit=6372
   ->  Sort (actual time=51.725..51.730 rows=21.00 loops=1)
         Sort Key: posts.id DESC
         Sort Method: top-N heapsort  Memory: 28kB
         Buffers: shared hit=6372
         ->  Nested Loop (actual time=0.063..35.652 rows=40020.00 loops=1)
               Buffers: shared hit=6372
               ->  Append (actual time=0.034..0.931 rows=2001.00 loops=1)
                     Buffers: shared hit=14
                     ->  Seq Scan on follows f (actual time=0.033..0.688 rows=2000.00 loops=1)
                           Filter: (follower_id = '1000002'::bigint)
                           Rows Removed by Filter: 52
                           Buffers: shared hit=14
                     ->  Result (actual time=0.003..0.004 rows=1.00 loops=1)
               ->  Limit (actual time=0.004..0.013 rows=20.00 loops=2001)
                     Buffers: shared hit=6358
                     ->  Index Scan using ix_posts_author_id on posts (actual time=0.004..0.011 rows=20.00 loops=2001)
                           Index Cond: (author_id = f.followee_id)
                           Index Searches: 2001
                           Buffers: shared hit=6358
 Planning Time: 0.341 ms
 Execution Time: 51.849 ms
```

Rejected `IN (followees)` form, reader following 2,000 (note the 39,981,938 rows removed by the join filter):

```text
 Limit (actual time=4679.252..4683.544 rows=21.00 loops=1)
   Buffers: shared hit=257
   ->  Nested Loop Semi Join (actual time=4679.250..4683.538 rows=21.00 loops=1)
         Join Filter: (posts.author_id = f.followee_id)
         Rows Removed by Join Filter: 39981938
         Buffers: shared hit=257
         ->  Index Scan Backward using posts_pkey on posts (actual time=0.036..17.845 rows=19981.00 loops=1)
               Index Searches: 1
               Buffers: shared hit=243
         ->  Materialize (actual time=0.000..0.074 rows=2001.00 loops=19981)
               Storage: Memory  Maximum Storage: 79kB
               Buffers: shared hit=14
               ->  Append (actual time=0.027..0.681 rows=2001.00 loops=1)
                     Buffers: shared hit=14
                     ->  Seq Scan on follows f (actual time=0.026..0.440 rows=2000.00 loops=1)
                           Filter: (follower_id = 1000002)
                           Rows Removed by Filter: 52
                           Buffers: shared hit=14
                     ->  Subquery Scan on "*SELECT* 2" (actual time=0.004..0.007 rows=1.00 loops=1)
                           ->  Result (actual time=0.002..0.003 rows=1.00 loops=1)
 Planning Time: 0.290 ms
 Execution Time: 4683.702 ms
```

## Reproduce

With `docker compose -f deploy/compose.dev.yaml up -d` running, pipe a script into
`docker compose -f deploy/compose.dev.yaml exec -T postgres psql -U insta -d insta` that:

1. `BEGIN`s, inserts 3,000 users and 20 posts each with TSID-shaped ids
   (`(epoch_ms << 22) | n`) over the last 30 days, and the two readers' follows;
2. runs `ANALYZE` on `users`, `posts` and `follows`;
3. runs `EXPLAIN (ANALYZE, BUFFERS, COSTS OFF)` on the query above for both readers;
4. `ROLLBACK`s, so the dev database is unchanged.

`add-synthetic-data-generator` replaces this with the real seeded dataset used by the load tests.

## Known limits of the naive query

- Latency grows with follow count: about 50 ms of database time per page at 2,000 follows on this
  dataset, before network and hydration. The timelines below remove that cost for the newest 300
  entries.
- No ranking and no "new posts" push.

## Timelines (Tier 2: fan-out on write)

Each reader has a precomputed timeline in Valkey: a sorted set `tl:<userId>` of post ids, scored by
the post's creation time (taken from its TSID), capped at 300 entries. Postgres stays the source of
truth; a timeline is a cache that can be lost at any time and is rebuilt on the next read. Design:
`openspec/changes/add-fanout-timelines/design.md` (archived with the change).

```mermaid
flowchart LR
  publish["post.process-media publishes<br/>(PROCESSING to PUBLISHED)"] -->|after commit| own["tl:author<br/>(if it exists)"]
  publish -->|same transaction| job["post.published job"]
  job --> fanout["fan-out: author + followers,<br/>1,000 per Valkey round trip"]
  fanout -->|insert only where the key exists| tl[("tl:follower")]
  follow["follow"] -->|same transaction| backfill["feed.backfill job:<br/>followee's 20 newest posts"]
  backfill --> tl
  read["GET /api/v1/feed"] -->|key missing| rebuild["rebuild: naive query,<br/>newest 300 published"]
  rebuild --> tl
  read -->|slice + hydrate| tl
  read -->|past the cached window| naive["naive query from the cursor"]
```

- **Who gets a timeline.** Only readers: a read creates the key (rebuild) and every read refreshes
  a 30-day TTL. Fan-out and backfill insert only into keys that exist and never touch the TTL, so
  someone who stopped reading costs nothing after 30 days. Valkey runs with
  `maxmemory-policy volatile-lru`: under memory pressure it evicts timelines, which rebuild.
- **Ordering.** Score = creation time in milliseconds, member = the id zero-padded to 20 digits, so
  equal scores sort by id and `(score desc, id desc)` is exactly the naive `ORDER BY id DESC`.
  Rebuilds, deep pages and the cursor (`v1:<millis>:<id>`, unchanged) share that order.
- **Read.** Slice the timeline after the cursor, then hydrate the ids in one query that keeps only
  published posts whose author is the reader or someone they follow now. Ids that come back
  without a row (unfollowed author, deleted post) are dropped from the page and removed from the
  timeline (`feed.lazy.cleanup`); up to 3 slices refill a page. The reader's own PROCESSING and
  FAILED posts are merged in from Postgres on every read and never cached. When the timeline runs
  out, the page continues with the naive query from the last id, so paging goes past 300 entries
  without gaps or duplicates.
- **Delivery.** `post.published` (enqueued once, with the publish) delivers before recording its
  timers, so a retried delivery records each timer once. Followers are paged by
  `(followee_id, created_at, follower_id)`, the existing followers-list index. A retry starts from
  the first page again; re-adding a member changes nothing, so retries never duplicate entries.
  The author gets the post right after the publish commits, without waiting for the job.
- **Follow backfill.** A follow enqueues `feed.backfill`, which adds the followee's 20 newest
  published posts. If the followee has more posts newer than the reader's oldest cached entry, the
  older ones are missing from the cached window until the next rebuild (accepted trade-off). They
  stay on the followee's profile.
- **Valkey down.** Reads fall back to the naive query (`feed.timeline.fallback`); fan-out and
  backfill jobs fail and retry with backoff, and rebuilds repair whatever they missed.
- **Strategy switch.** `app.feed.strategy=naive` serves every read from Postgres while publishing
  keeps filling timelines, so switching back needs no warm-up.

### High-follower authors (pull-merge)

Fan-out cost grows with the author's follower count, so authors with at least
`app.feed.celebrity-threshold` followers (default 10,000) are **pull authors**: their posts are
not fanned out. Readers merge their recent posts in at read time.

- **Classification.** The worker sets `users.pull_author` every `app.feed.reclassify-interval`
  (default 5 minutes): promoted at the threshold, demoted only below 90% of it, so an author
  hovering around 10,000 changes mode once. The follow transaction does no extra work.
- **Write side.** A pull author's post goes into their own timeline and into `ap:<authorId>`, a
  sorted set like a timeline (cap 300, no TTL). Fan-out records it under `feed.fanout.skipped`
  and writes no follower entries.
- **Read side.** The reader's followed pull authors are looked up once and cached for 60 s in
  `pf:<readerId>` (dropped when that reader follows or unfollows, so a new follow shows on the next
  read). The page is a k-way merge of `tl:<reader>` and each `ap:<author>`, read with the same strict
  "after the cursor" predicate and the same order, deduplicated by post id. Only entries at or
  above the newest "last entry" of a source that may hold more (or a cache that ran out) are
  taken, so the merge never skips anything; below that, the next window or the naive query
  continues. An `ap:` set rebuilt from fewer than 300 posts keeps its sentinel and is then known to
  be complete. A reader following more than 100 pull authors gets their candidates from one
  Postgres query instead.
- **Cursor.** Unchanged (`v1:<millis>:<id>`): every source uses the same total order, so the
  concatenated pages are the order-preserving union. A post published after page 1 sorts above
  it and appears on the next refresh, never inside later pages.
- **Crossings.** Upward: posts pushed earlier stay in timelines and are deduplicated against
  `ap:`. Downward: the demotion enqueues `feed.backfill_author`, which pushes the author's 20 newest
  posts to followers' timelines and deletes `ap:`; until it runs (seconds), older posts of that
  author can be briefly missing from cached pages. Later posts are fanned out normally.

Metrics: `feed.read{strategy}`, `feed.timeline.reads{result=hit|miss}`, `feed.timeline.rebuild`,
`feed.timeline.fallback`, `feed.lazy.cleanup`, `feed.fanout.entries`, `feed.publish_to_timeline`
(timer), and the observation timers `feed.fanout`, `feed.backfill`, `feed.timeline.read`,
`feed.hydrate`, `feed.deep_page`; for pull authors `feed.fanout.skipped`, `feed.pull_authors`
(gauge), `feed.pull_authors_per_read`, `feed.reclassify.changes{change}` and the timers
`feed.merge`, `feed.reclassify`, `feed.backfill_author`. Spans carry the same names; one trace
runs from create-post through `job post.process-media` and `job post.published` to `feed.fanout`.
