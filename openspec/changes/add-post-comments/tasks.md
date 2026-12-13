# Tasks

## 1. Data model

- [ ] 1.1 Add Flyway migration for `comments` (index `(post_id, id desc)`, cascade on post delete) and `posts.comment_count` default 0 per design D1; verify with an integration test that Hibernate `validate` passes.

## 2. Backend

- [ ] 2.1 Implement add comment (trim, 1-500 code points, post existence 404, insert + `comment_count + 1` in one transaction) and `POST /api/v1/posts/{postId}/comments`; verify with integration tests for 201 with trimmed text, blank 400, 501 characters 400, missing post 404, anonymous 401.
- [ ] 2.2 Implement `GET /api/v1/posts/{postId}/comments` (newest first, cursor helper, default 20, max 50, batch author hydration); verify with integration tests for 30 comments across two pages without gaps or duplicates, empty post, malformed cursor 400, deleted post 404, and constant statement count for 1 vs 20 comments.
- [ ] 2.3 Implement `DELETE /api/v1/comments/{commentId}` with the comment-author-or-post-author rule and `comment_count - 1` per design D2/D3; verify with integration tests for comment author 204, post author 204, unrelated user 403, missing 404, and that deleting a post removes its comments.
- [ ] 2.4 Add `commentCount` to `PostView` from the post row and update the OpenAPI document; verify a post read reflects 2 -> 3 -> 2 and regenerated web types type-check.

## 3. Web

- [ ] 3.1 Build the comment form (counter, blank disabled, error display) and list with "Load more comments" on `/p/:postId`, rendering text as plain text; verify with Testing Library tests for prepend on success, counter limit, and that `<b>hi</b>` renders literally.
- [ ] 3.2 Add the delete action shown to the comment author and the post author, updating list and `commentCount` in the cache; verify with component tests for visibility rules and cache update.
- [ ] 3.3 Add a Playwright E2E: user A creates a post; user B comments, sees count 1; user A opens the post, deletes B's comment, sees count 0; verify it passes against local compose.

## 4. Integration check

- [ ] 4.1 Run backend and web suites plus E2E locally; verify all pass.

## Workflow follow-up

- Archive the change after review (`openspec archive add-post-comments`) and verify `openspec/specs/post-comments` exists.
