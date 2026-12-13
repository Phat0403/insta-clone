# Tasks

## 1. Data model

- [ ] 1.1 Add Flyway migration for `post_likes` (pk `(post_id, user_id)`, index `(user_id, post_id)`, cascades) and `posts.like_count` default 0 per design D1; verify with an integration test that Hibernate `validate` passes.

## 2. Like and unlike

- [ ] 2.1 Implement the like/unlike service with conditional counter updates per design D2; verify with integration tests for first like, repeated like, unlike, unlike without like, and liking one's own post.
- [ ] 2.2 Add a concurrency integration test: 50 users like the same post in parallel threads, then 20 unlike in parallel; verify the final `like_count` equals the number of `post_likes` rows (30).
- [ ] 2.3 Expose `PUT` and `DELETE /api/v1/posts/{postId}/like` returning `{liked, likeCount}`; verify with integration tests for 200 responses, 404 on unknown and deleted posts, 401 anonymous, and that a deleted post's likes are removed by cascade.

## 3. Post representation

- [ ] 3.1 Add `likeCount` and `likedByMe` to `PostView` via a batch loader in `PostHydrator` per design D4; verify with integration tests that the single post read reflects 3 -> 4 -> 3 transitions and liked state per user, and that the statement count stays constant for 1 vs 20 posts.
- [ ] 3.2 Update the OpenAPI document and regenerate web types; verify the web project type-checks.

## 4. Web

- [ ] 4.1 Build `LikeButton` (target-state mutation, optimistic update across cached posts, rollback on error, accessible pressed state) and place it on the post page; verify with Testing Library tests for optimistic count, rollback on a failed request, and `aria-pressed`.
- [ ] 4.2 Add a Playwright E2E: user A creates a post; user B opens it, likes it (count 1, filled heart), reloads (still 1, liked), unlikes (count 0); verify it passes against local compose.

## 5. Integration check

- [ ] 5.1 Run backend and web suites plus E2E locally; verify all pass.

## Workflow follow-up

- Archive the change after review (`openspec archive add-post-likes`) and verify `openspec/specs/post-likes` contains "Like count" verbatim for `add-buffered-like-counters` to modify.
