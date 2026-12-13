# Proposal

## Why

Comments complete the Tier 1 social loop on a post. The baseline keeps them flat (no replies) and counts them on the
post row so every post read can show a comment count without extra work.

## What Changes

- Add a plain-text comment (1 to 500 characters after trimming) to any existing post.
- List a post's comments newest first with cursor pagination (default 20, max 50).
- Delete a comment: its author can delete it, and the post's author can delete any comment on their post.
- Each post exposes `commentCount`, maintained synchronously on the post row.
- Web: comment list with "load more", comment form, and delete action on the post page.
- Tests: unit, integration, Playwright E2E for commenting on and deleting a comment.

## Capabilities

### New Capabilities

- `post-comments`: flat comments on posts: create, list (newest first, cursor-paginated), delete by comment author or
  post author, and the comment count exposed with every post.

### Modified Capabilities

(none)

## Impact

- Depends on `add-photo-posts` (posts table, post representation and hydrator, post page) and transitively
  `add-user-auth`, `add-user-profile` (author info).
- Backend: Flyway migration adding `comments` and `posts.comment_count`; endpoints
  `POST /api/v1/posts/{postId}/comments`, `GET /api/v1/posts/{postId}/comments`, `DELETE /api/v1/comments/{commentId}`;
  post representation gains `commentCount`.
- Web: comments section on the post page.
- Consumers: `add-synthetic-data-generator` writes comments; `add-naive-home-feed` shows the count when present.
