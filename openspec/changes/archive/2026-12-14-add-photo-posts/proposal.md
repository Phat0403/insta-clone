# Proposal

## Why

Posts are the core content of the product: likes, comments, the home feed, the synthetic dataset and the Tier 2
media pipeline all build on them. With direct uploads in place (`add-media-upload`), users can now publish photos.

## What Changes

- Create a post from 1 to 10 of the author's own uploaded media (carousel, order preserved) with an optional caption
  of up to 2,200 characters. The post is visible immediately (Tier 1; Tier 2 modifies this to a processing state).
- View a single post with its author, ordered media, caption and creation time.
- Delete one's own post; its media become unattached and are cleaned up by the existing orphan cleanup.
- Profile grid: a user's posts, newest first, cursor-paginated (default 20, max 50).
- A shared post representation and batch loader that later changes (likes, comments, feed) extend.
- Web: create-post page (pick up to 10 images, reorder, caption, upload with progress, publish), post page with a
  carousel, profile grid on the profile page, delete from the post page.
- Tests: unit, integration (Testcontainers), Playwright E2E for create -> see in grid -> open -> delete.

## Capabilities

### New Capabilities

- `posts`: creating photo posts (carousel + caption), viewing a single post, deleting own posts, and listing a
  user's posts as a profile grid.

### Modified Capabilities

(none)

## Impact

- Depends on `add-media-upload` (uploaded media, attach/detach, public URLs) and therefore on `add-user-auth` and
  `add-user-profile` (author info, profile page hosting the grid).
- Backend: Flyway tables `posts` and `post_media`; endpoints `POST /api/v1/posts`, `GET /api/v1/posts/{postId}`,
  `DELETE /api/v1/posts/{postId}`, `GET /api/v1/users/{username}/posts`.
- Web: new routes for creating and viewing posts; profile page gains the grid.
- Consumers: `add-post-likes`, `add-post-comments`, `add-naive-home-feed`, `add-synthetic-data-generator`,
  `add-outbox-job-queue`; `add-media-processing-pipeline` will MODIFY "Post visibility after creation".
