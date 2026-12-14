# Home feed (Tier 1: fan-out on read)

`GET /api/v1/feed` returns the reader's own posts and those of everyone they follow, newest first,
20 per page (1 to 50). This is the **intentional baseline**: one query per page, computed when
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

## Known limits (by design, until Tier 2)

- Latency grows with follow count: about 50 ms of database time per page at 2,000 follows on this
  dataset, before network and hydration. Tier 2 reads precomputed timelines instead.
- Feed pages download original images (up to 20 MB each); the media pipeline adds resized variants.
- No ranking, no "new posts" push, no caching.
