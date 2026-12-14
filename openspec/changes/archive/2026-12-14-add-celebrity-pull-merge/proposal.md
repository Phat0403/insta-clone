# Proposal

## Why

With pure fan-out-on-write (`add-fanout-timelines`), one post by an account with 1M followers costs 1M timeline writes and can hold the job queue for minutes, breaking the freshness bound for everyone else. Hybrid delivery (push for normal authors, pull at read time for high-follower authors) bounds the per-post write cost while keeping feed reads fast.

## What Changes

- Authors with a follower count at or above a configurable threshold (default 10,000) are classified as pull authors; their posts are not fanned out to follower timelines.
- At read time the feed merges the reader's timeline with the recent posts of the pull authors they follow, in one total newest-first order with a cursor that stays correct across both sources.
- A per-author recent-posts cache for pull authors (rebuildable from Postgres) keeps the merge cheap for many readers.
- Classification is re-evaluated periodically with hysteresis, so threshold crossings (up or down) neither lose nor duplicate posts in feeds.
- Following a pull author shows their recent posts on the next feed read (no backfill wait).
- Metrics and spans for merge cost, pull-author count per read and fan-out writes avoided.

## Capabilities

### New Capabilities

_None._

### Modified Capabilities

- `home-feed`: ADDED requirements for high-follower author delivery at read time, configurable threshold, threshold-crossing continuity, merged ordering, cursor correctness across merged sources, and immediate visibility after following a high-follower author. Existing requirements are unchanged.

## Impact

- Depends on: `add-fanout-timelines` (timeline model, fan-out job, read path, (score, id) cursor). Transitively `add-follow-graph` (follower counts), `add-outbox-job-queue`, `add-naive-home-feed`.
- Backend: Flyway migration adding `users.pull_author` (boolean, default false) + partial index; fan-out handler skip; feed read merge; worker scheduled reclassification and demotion backfill job; configuration `app.feed.celebrity-threshold`.
- Valkey: one recent-posts sorted set per pull author (a few dozen keys at demo scale).
- No API change; synthetic data from `add-synthetic-data-generator` already contains 10k-50k-follower accounts for testing and measurement in `measure-feed-and-media`.
