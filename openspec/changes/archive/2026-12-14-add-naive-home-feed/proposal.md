# Proposal

## Why

The home feed is the main screen of the product and the first of the two Tier 2 deep problems. Before building hybrid
fan-out, the project needs a simple, correct fan-out-on-read feed that is measured on purpose (M2 load tests) so the
later Tier 2 work has an honest baseline to beat.

## What Changes

- New home feed endpoint: posts by the users the reader follows plus the reader's own posts, newest first,
  cursor-paginated (default 20, max 50), computed at read time with one Postgres query (fan-out-on-read).
- Each feed item is the full post representation: author, ordered media URLs, caption, creation time, like count,
  liked-by-me (and comment count when `add-post-comments` is present), hydrated in batch with a constant number of
  queries per page.
- New users with no follows and no posts get an empty feed (not an error); deleted posts never appear.
- Feed read latency is recorded as a metric so the M2 baseline and later Tier 2 runs measure the same thing.
- Web: home page with infinite scroll of post cards (carousel, like button, comment count link) and an empty state.
- Tests: unit, integration (ordering, pagination, empty, deleted, N+1 guard), Playwright E2E: follow a user and see
  their post in the feed.

## Capabilities

### New Capabilities

- `home-feed`: the signed-in user's home feed: which posts it contains, their order, pagination, and what each item
  shows.

### Modified Capabilities

(none)

## Impact

- Depends on `add-follow-graph` (follows table, follow/unfollow), `add-photo-posts` (posts, post representation,
  batch hydrator, post card pieces) and `add-post-likes` (like count, liked-by-me batch loader). Uses the metrics setup
  from `add-observability-baseline`.
- Backend: `GET /api/v1/feed`; a feed query via JdbcClient; possibly an extra index on `posts`.
- Web: `/` becomes the feed for signed-in users; reusable `PostCard`.
- Consumers: `add-feed-load-tests` measures this baseline; `add-fanout-timelines` and `add-celebrity-pull-merge` ADD
  requirements to `home-feed` and keep this endpoint, response and cursor format.
