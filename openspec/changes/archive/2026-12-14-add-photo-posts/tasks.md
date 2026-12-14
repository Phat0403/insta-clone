# Tasks

## 1. Data model

- [x] 1.1 Add Flyway migration for `posts` (index `(author_id, id desc)`) and `post_media` (unique `media_id`, cascade on post delete) per design D1; verify with an integration test that Hibernate `validate` passes on Testcontainers Postgres.

## 2. Create post

- [x] 2.1 Implement request validation for `POST /api/v1/posts` (1-10 distinct media ids, caption <= 2,200 code points, verbatim storage); verify with unit tests for 0, 11 and duplicate ids, and 2,200 vs 2,201 characters including emoji.
- [x] 2.2 Implement the create transaction (insert post, bulk conditional attach, `post_media` positions, `users.post_count + 1`, rollback with 404/409 classification) per design D3; verify with integration tests for success (order kept, count incremented), pending media 409, other user's media 404, reused media 409, and that a failed request leaves no post, no attached media and an unchanged count.
- [x] 2.3 Implement `PostView` and the batch `PostHydrator` (authors and media loaded in one query each) per design D5; verify with a test asserting a constant number of SQL statements when hydrating 1 vs 20 posts.

## 3. Read and delete

- [x] 3.1 Implement `GET /api/v1/posts/{postId}` using the hydrator; verify with integration tests for 200 by another user, 404 unknown id, 401 anonymous.
- [x] 3.2 Implement `DELETE /api/v1/posts/{postId}` (403 non-author, detach media, `post_count - 1`, hard delete) per design D4; verify with integration tests that the post then reads 404, media rows have `attached_at` null and `detached_at` set, the count decreased, a second delete returns 404, and a non-author gets 403.
- [x] 3.3 Implement `GET /api/v1/users/{username}/posts` with the versioned opaque cursor (`limit + 1` fetch, default 20, max 50, 400 on malformed cursor, 404 unknown user); verify with integration tests for 25 posts across two pages without gaps or duplicates, cap at 50, empty user, invalid cursor, and that a newly created post is first on the next request.
- [x] 3.4 Publish all endpoints in the OpenAPI document with problem+json errors; verify generated web types compile.

## 4. Web

- [x] 4.1 Build the `/create` page (pick up to 10 images, reorder, caption counter, sequential `uploadImage` with progress, publish, keep uploaded ids on retry, navigate to the post); verify with Testing Library tests for the 10-image limit, caption counter, and retry without re-upload.
- [x] 4.2 Build the `/p/:postId` page (carousel with arrows/dots, author header with avatar, caption as plain text, author-only delete with confirm, 404 state); verify with component tests for carousel navigation, delete visibility and the not-found state.
- [x] 4.3 Add the profile grid to `/:username` (3 columns, square thumbnails, carousel icon, infinite scroll, empty state); verify with component tests for pagination trigger and empty state.
- [x] 4.4 Add a Playwright E2E: sign up, create a 2-image post with a caption, see it first in the profile grid with the updated posts count, open it, swipe the carousel, delete it, see the grid empty; verify it passes against local compose.

## 5. Integration check

- [x] 5.1 Run the backend and web test suites plus the E2E suite locally; verify all pass and that deleted-post media are removed by the worker's orphan cleanup when the clock is advanced in the cleanup integration test.

## Workflow follow-up

- Archive the change after review (`openspec archive add-photo-posts`) and verify `openspec/specs/posts` contains "Post visibility after creation" verbatim for `add-media-processing-pipeline` to modify.
