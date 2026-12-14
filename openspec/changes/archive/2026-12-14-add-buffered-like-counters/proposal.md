# Proposal

## Why

Tier 1 likes update `posts.like_count` synchronously in the like transaction. At the design target (~930 likes/s peak) and especially on a popular post, every like contends for the same row lock, so like latency and Postgres load grow with popularity. Buffering increments in Valkey and flushing them periodically removes the hot row from the request path, at the cost of a short, bounded delay in the displayed count.

## What Changes

- Like/unlike still records or removes the like durably and synchronously; the requesting user's liked state is correct immediately.
- The like count update becomes asynchronous: increments/decrements are buffered in Valkey and applied to `posts.like_count` by a periodic flush in the worker. Displayed counts converge within 10 seconds.
- Reconciliation recomputes counts from the likes table to repair drift after Valkey loss or a crash during flush.
- If Valkey is unavailable on the write path, the count is updated synchronously in Postgres (Tier 1 behavior) so likes never fail because of the buffer.
- Metrics and spans for buffered deltas, flush duration/lag and reconciliation corrections.
- Web: the like button keeps its optimistic update for the liker; no API shape change.

## Capabilities

### New Capabilities

_None._

### Modified Capabilities

- `post-likes`: MODIFIED requirement `Like count` (count becomes eventually consistent within 10 seconds; liked state stays immediate) and ADDED requirements `Like count recovery` (counts repaired from durable like records after buffer loss) and `Likes available without the buffer` (likes never fail because of the buffer).

## Impact

- Depends on: `add-post-likes` (likes table, `posts.like_count`, like/unlike endpoints, `Like count` requirement) and `add-feed-load-tests` (baseline like throughput/latency to compare). Uses the worker from `bootstrap-project-skeleton` and metrics/tracing from `add-observability-baseline`.
- Backend: like service write path, new worker scheduled jobs (flush, reconciliation); no schema change.
- Valkey: one small key per recently liked post plus a dirty set; safe to lose (repaired by reconciliation).
- Measured in `measure-feed-and-media` (like throughput and latency before/after).
