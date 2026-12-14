# Proposal

## Why

Likes are the most frequent write in the product (~930/s at peak in the capacity model) and every post read shows a
like count and the viewer's liked state. Tier 1 needs a correct, simple synchronous implementation that the home feed
can hydrate and that `add-buffered-like-counters` later replaces with buffered counting, measured against this baseline.

## What Changes

- Like and unlike a post; both operations are idempotent and return the resulting liked state and like count.
- Each post read exposes `likeCount` and `likedByMe`, maintained synchronously as a counter on the post row in the same
  transaction as the like/unlike.
- Batch "liked by me" lookup plugged into the shared post hydrator so lists (feed) stay N+1-free.
- Web: like button with optimistic update on the post page (and every place that renders a post card).
- Tests: unit, integration (including concurrent likes), Playwright E2E for liking and unliking another user's post.

## Capabilities

### New Capabilities

- `post-likes`: liking and unliking posts, and the like count plus liked-by-me state exposed with every post.

### Modified Capabilities

(none)

## Impact

- Depends on `add-photo-posts` (posts table, post representation and hydrator) and transitively `add-user-auth`.
- Backend: Flyway migration adding `post_likes` and `posts.like_count`; endpoints `PUT /api/v1/posts/{postId}/like`,
  `DELETE /api/v1/posts/{postId}/like`; post representation gains `likeCount`, `likedByMe`.
- Web: like button component and query cache updates.
- Consumers: `add-naive-home-feed` hydrates like data; `add-synthetic-data-generator` writes likes;
  `add-buffered-like-counters` will MODIFY "Like count".
