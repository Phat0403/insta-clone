# Tasks

## 1. Feed query and cursor

- [x] 1.1 Implement the `v1:<score>:<postId>` cursor codec with score derived from the TSID (design D2); verify unit tests for round trip, malformed input, and score/id mismatch rejection.
- [x] 1.2 Implement the fan-out-on-read query with JdbcClient (design D1, `limit + 1` fetch); verify integration tests that A following B and C (not D) gets A, B and C posts newest first and none of D's.
- [x] 1.3 Capture EXPLAIN (ANALYZE, BUFFERS) for a reader with few and with many follows on a locally seeded dataset and commit them with the query in `docs/architecture/feed.md`, stating this is the intentional baseline; verify the document renders and the plans match the committed query.

## 2. Endpoint and hydration

- [x] 2.1 Implement `GET /api/v1/feed` (default 20, clamp to 50, 400 bad cursor, 401 anonymous) returning hydrated `PostView` items via `PostHydrator`; verify integration tests for 45 posts paged as 20/20/5 with a null final cursor, page size 200 capped at 50, new post between pages not duplicated, and an empty feed for a brand-new user.
- [x] 2.2 Add the deleted-post integration test (delete a post that would be on page 2 after page 1 was fetched) and the per-reader liked-state test; verify both pass.
- [x] 2.3 Add the N+1 guard test counting SQL statements for a page of 1 post vs 50 posts from 50 authors (design D3); verify the counts are equal.
- [x] 2.4 Add the `feed.read` timer with `strategy=naive` and span attributes (design D5); verify a test reads the meter registry after a feed call and the timer count increased.
- [x] 2.5 Publish the endpoint in the OpenAPI document and regenerate web types; verify the web project type-checks.

## 3. Web

- [x] 3.1 Extract `PostCard` from the post page (author header, carousel, `LikeButton`, caption, comment count link, relative time) and reuse it on `/p/:postId`; verify the existing post page tests still pass and a `PostCard` unit test renders all fields.
- [x] 3.2 Build the home feed page at `/` (infinite scroll, loading/error states, restart from top on 400, empty state with create-post link, invalidation after create/follow/unfollow); verify Testing Library tests for empty state, next-page fetch on sentinel visibility, and restart on 400.
- [x] 3.3 Add a Playwright E2E: user B creates a post; new user A sees the empty feed, follows B from B's profile, returns to `/` and sees B's post, likes it from the feed; verify it passes against local compose.

## 4. Integration check

- [x] 4.1 Run backend and web suites plus all E2E tests locally; verify all pass and the feed loads with a manually created account following two users.

## Workflow follow-up

- Archive the change after review (`openspec archive add-naive-home-feed`) and verify `openspec/specs/home-feed` contains "Home feed content" for `add-fanout-timelines` and `add-celebrity-pull-merge` to extend.
- Run the M2 baseline measurement (`add-feed-load-tests`) before any Tier 2 feed change is merged.
