# Design

## Context

See proposal.md for motivation. Available from earlier changes: `follows(follower_id, followee_id, created_at,
pk(follower_id, followee_id))` (`add-follow-graph`); `posts(id, author_id, caption, created_at, like_count,
[comment_count])` with index `(author_id, id desc)`, hard delete with cascades, `PostView` and the batch `PostHydrator`
(`add-photo-posts`); `likedByMe` batch loader (`add-post-likes`). Post ids are TSIDs whose high bits are the creation
epoch milliseconds. Downstream `add-fanout-timelines` and `add-celebrity-pull-merge` keep this endpoint, response and
cursor, and order everything by (score desc, id desc) with score = creation ms from the id.

## Goals / Non-Goals

**Goals:**
- The simplest correct feed: one query over followees + self, newest first. **This is the intentional baseline**: it is
  built to be measured by `add-feed-load-tests` (users with ~50 / 500 / 2000 follows) and later compared with the Tier 2
  hybrid fan-out in `measure-feed-and-media`. It is not tuned beyond indexes, so the comparison is honest.
- A stable API contract (endpoint, item shape, cursor) that Tier 2 can serve from a different source.
- Constant query count per page (no N+1).

**Non-Goals:**
- Caching, precomputed timelines, ranking, ads, suggested posts, "seen" tracking, real-time push of new posts.
- Claims about 1M DAU: this design is expected to degrade for readers with thousands of follows; the load tests will
  quantify how much.

## Decisions

### D1. Fan-out-on-read query
JdbcClient (hot read path, explicit SQL) instead of JPA:
```sql
select p.id, p.author_id, p.caption, p.created_at, p.like_count, p.comment_count
from posts p
where p.author_id in (select f.followee_id from follows f where f.follower_id = :me
                      union all select :me)
  and p.id < :cursorId
order by p.id desc
limit :limit + 1
```
Postgres can use the `(author_id, id desc)` index per author and merge, or scan by id and filter; which plan wins
depends on follow count and is exactly what the baseline should reveal. The EXPLAIN (ANALYZE, BUFFERS) output for a
small and a large follower is committed in `docs/architecture/feed.md` together with the query. `comment_count` is
selected only if `add-post-comments` has landed (the column is part of `PostView` then).
*Alternatives:* fan-out-on-write timelines (Tier 2, by plan); `join follows` instead of `in (...)` (equivalent plans in
Postgres; the `union all :me` form keeps own posts without a self-follow row).

### D2. Cursor
Opaque base64url of `v1:<score>:<postId>` where score = creation epoch ms decoded from the TSID, matching the
(score, post_id) cursor that Tier 2 uses. Because the score is derived from the id, ordering by `id desc` equals
ordering by (score desc, id desc), so the naive query only needs `p.id < :cursorId`; the score is carried for
forward compatibility and checked for consistency with the id (mismatch -> 400). New posts always have larger ids, so
pages requested with an old cursor never repeat items; deleted posts are simply absent rows.
*Alternative:* id-only cursor: would force a cursor format change (and invalidate client cursors) when timelines land.

### D3. Batch hydration
The page's post rows go through `PostHydrator`: authors (1 query, `id = any(?)`), media (1 query over `post_media` join
`media` ordered by `post_id, position`), liked-by-me (1 query); counts come from the post rows. Total per page:
1 feed query + 3 hydration queries, regardless of page size. Guarded by an integration test that counts statements
(datasource-proxy or Hibernate statistics) for 1 vs 50 items from 50 authors.

### D4. API and errors
`GET /api/v1/feed?cursor=&limit=` -> `200 {items: PostView[], nextCursor: string|null}`; `limit` clamped to 1..50
(default 20); malformed cursor -> 400 problem+json; no token -> 401. The feed is always the caller's own (no user
parameter).

### D5. Measurement hooks
Micrometer timer `feed.read` (tags: `strategy=naive`, outcome) with percentile histograms enabled, plus a span
attribute with the number of followees and returned items, so k6 results can be correlated with server-side latency
and traces. `add-fanout-timelines` adds `strategy=timeline` on the same timer.

### D6. Web
`/` for signed-in users renders the feed with `useInfiniteQuery` + IntersectionObserver sentinel. `PostCard` (author
header with avatar, carousel, `LikeButton`, like count, caption, comment count linking to `/p/:postId`, relative time)
is extracted from the post page and reused. Empty state: "Your feed is empty. Follow people to see their posts here"
with a link to create a first post. After creating a post or following/unfollowing, the feed query is invalidated.
Images use `loading="lazy"` and fixed square-ish containers (`aspect-ratio: 4/5`, `object-cover`) since Tier 1 has no
width/height metadata.

### D7. Implementation notes
- **Query changed from D1.** The `author_id IN (followees UNION ALL me)` form (and the equivalent `JOIN`) is planned by Postgres 18 as a nested-loop semi-join that compares every recent post with every followee: 4.7 s per page for a reader with 2,000 follows on a 60,000-post dataset. The feed uses a per-author top-N instead (`CROSS JOIN LATERAL (... WHERE author_id = a.id ORDER BY id DESC LIMIT :fetch)`), 1.2 ms at 50 follows and 52 ms at 2,000. It is still plain fan-out on read whose cost grows with follow count, so the baseline stays honest without a pathological plan. Plans and numbers: `docs/architecture/feed.md`.
- Page size follows the shared rule (1 to 50, otherwise 400) like every other list; the "Page size capped" scenario was changed from clamping accordingly.
- `feed.read` is recorded through the Micrometer Observation API (`strategy=naive` low-cardinality tag, item count as a high-cardinality value); with tracing (observability change) the same observation becomes a span. Error outcome comes from the observation's `error` tag rather than a separate `outcome` tag.
- TSID cursors are decoded with `KeysetCursor.decodeTsidOrNull`, which rejects a sort key that differs from the id's timestamp; the profile grid and comments use it too.
- Web: the feed replaced the placeholder home page; the empty state keeps the "Welcome, <username>" heading. `PostCard`, `Carousel` and `PostAuthorHeader` are shared with the post page; liking and commenting update every cached copy of a post (post page and feed pages).

## Risks / Trade-offs

- [Feed latency grows with follow count and post volume (scan/merge over many authors)] -> intended: that is the
  baseline to measure. Mitigation for the live demo: small real dataset; Tier 2 replaces the read path.
- [`IN` list of ~2000 followees per read on the synthetic dataset] -> measured, not optimized here.
- [Large originals in the feed (no variants yet)] -> bytes per feed page are measured in M2 and fixed by Tier 2 variants.
- [Cursor format coupling with Tier 2] -> versioned prefix allows a future format change with a clean 400 for stale
  cursors; the web client restarts from the top on 400.

## Migration Plan

No schema change expected (existing indexes suffice); if EXPLAIN shows otherwise, an additive index migration is added.
Rollback = previous image.
