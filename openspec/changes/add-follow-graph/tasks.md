# Tasks

## 1. Schema

- [ ] 1.1 Add Flyway migration for `follows` (composite PK, self-follow `CHECK`, two list indexes per design D1); verify the Testcontainers context test passes and inserting a self-follow row fails on the constraint.

## 2. Follow and unfollow

- [ ] 2.1 Implement the follow transaction (target lookup, self-follow 400, ordered `FOR UPDATE` on both user rows, `ON CONFLICT DO NOTHING`, conditional counter increments) behind `PUT /api/v1/users/{username}/follow`; verify with integration tests for first follow, repeated follow, unknown user 404 and self-follow 400 with unchanged counts.
- [ ] 2.2 Implement unfollow behind `DELETE /api/v1/users/{username}/follow` with conditional decrements; verify with integration tests for unfollow and repeated unfollow, asserting counts.
- [ ] 2.3 Add concurrency integration tests: 10 parallel follows of the same pair, mutual follows in parallel (no deadlock, both succeed), and follow/unfollow interleavings, each asserting counters equal `COUNT(*)` from `follows`.
- [ ] 2.4 Extend `docs/architecture/counters.md` with the follow counters' repair query; verify it reports zero drift after the concurrency tests' dataset.

## 3. Lists and follow state

- [ ] 3.1 Implement the reusable opaque cursor codec and page-size validation in `common`; verify with unit tests for round-trip, tampered/garbage cursors rejected, and limits 0/51 rejected.
- [ ] 3.2 Implement `GET /api/v1/users/{username}/followers` and `/following` with keyset pagination (limit+1) and batched `followedByMe`; verify with integration tests: 25 followers -> 20 + 5 pages, newest first, no duplicates when a follow happens between pages, unknown user 404, and a query-count assertion showing a constant number of SQL statements per page.
- [ ] 3.3 Add `followedByMe` to the profile response; verify with integration tests for followed, not followed and own profile (false).

## 4. Web

- [ ] 4.1 Regenerate API types and build `FollowButton` with optimistic update and rollback; verify with Vitest/Testing Library tests for Follow -> Following with count +1 and rollback plus error message on a failed request, and no button on the own profile.
- [ ] 4.2 Build `/:username/followers` and `/:username/following` pages with infinite scroll and per-row follow toggles, and link the profile counts to them; verify with Testing Library tests that a second page loads when the sentinel becomes visible and rows link to profiles.
- [ ] 4.3 Add the Playwright E2E: users A and B exist (created via API); B opens A's profile, clicks Follow, sees the count go up, opens A's followers page and sees B, then unfollows and the count returns; verify it passes locally and in CI.

## 5. Integration check

- [ ] 5.1 Run the backend test suite, web unit tests and all E2E specs so far (auth, profile, follow) on the local compose stack, and check the OpenAPI document lists the follow and list endpoints with their problem responses.

## Workflow follow-up

- Archive the change after review (`openspec archive add-follow-graph`) and verify `openspec/specs/follow-graph/spec.md` was created.
