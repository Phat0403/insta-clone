# Proposal

## Why

The Tier 1 home feed is computed on every read (fan-out-on-read over all followees), so its cost grows with the number of follows and it is the slowest, most frequent query in the system (~460 feed reads/s at the 1M DAU design target). Precomputing per-user timelines at publish time (fan-out-on-write) turns a feed read into a small cache lookup plus batch hydration, and the baseline measured in `add-feed-load-tests` gives a number to beat.

## What Changes

- On publish (post reaches PUBLISHED), the existing `post.published` outbox job (enqueued exactly once with the PUBLISHED transition) additionally pushes the post id into the cached timeline of every **active** follower.
- Each user's timeline is a capped (300 entries), rebuildable cache; Postgres stays the source of truth.
- The author's own post is inserted into their own timeline at publish time (read-your-writes), without waiting for fan-out.
- Feed reads serve from the timeline, filter unfollowed authors and deleted posts at read time, and rebuild the timeline from Postgres when it is missing (inactive user, eviction, cache restart).
- Following a user backfills the followee's 20 most recent posts into the follower's timeline.
- Pages older than the cached window are served from Postgres so pagination stays complete.
- Fan-out is idempotent (set semantics), so job retries never create duplicate feed entries.
- Feed strategy is switchable by configuration (`naive` | `timeline`) so before/after measurements and rollback use the same build.
- New trace spans and metrics for fan-out, timeline reads, rebuilds and publish-to-timeline latency.
- No API shape change: the home feed endpoint, response and cursor format remain as defined by `add-naive-home-feed`.

## Capabilities

### New Capabilities

_None._

### Modified Capabilities

- `home-feed`: ADDED requirements for follower freshness, own-post immediacy, unfollow hiding, follow backfill, inactive-user rebuild, duplicate-free delivery, recovery from timeline loss, and pagination beyond the cached window. The existing `Home feed content` requirement is unchanged.

## Impact

- Depends on: `add-feed-load-tests` (baseline numbers and k6 scenarios), `add-outbox-job-queue` (job enqueue/claim/retry, traceparent propagation), `add-media-processing-pipeline` (PUBLISHED transition that triggers fan-out). Transitively relies on `add-naive-home-feed`, `add-follow-graph`, `add-photo-posts`, `add-observability-baseline`.
- Backend: `api` feed read path (timeline read, rebuild, hydration filter), follow service (enqueue backfill), `worker` `post.published` handler (fan-out step), after-commit own-timeline insert in the publish step, new `feed.backfill` handler. No schema migration: activity is tracked by the timeline's own expiry in Valkey.
- Valkey: new keys per active user (~20 GB at design target, a few MB at demo scale); must remain safe to lose.
- Unblocks `add-celebrity-pull-merge`, `measure-feed-and-media`, `add-slo-alerts`.
