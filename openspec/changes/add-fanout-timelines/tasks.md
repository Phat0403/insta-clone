# Tasks

## 1. Timeline store

- [x] 1.1 Add a `TimelineStore` in `backend/common` with Lua scripts for insert-if-exists (+ trim to 300 + no TTL change), read slice by (score, id) cursor with TTL refresh, sentinel create, bulk add and remove; verify with a Testcontainers Valkey test covering cap, set semantics (double insert = one entry), no-op on missing key, and sentinel never returned.
- [x] 1.2 Add score derivation from the post id (creation epoch ms) shared by timeline, rebuild and cursor code; verify a unit test that ordering by (score desc, id desc) equals ordering by id desc for ids generated in the same millisecond.
- [x] 1.3 Configure Valkey `maxmemory-policy volatile-lru` in `deploy/` compose files and local compose; verify `CONFIG GET maxmemory-policy` returns it in the local stack.

## 2. Feed read path

- [x] 2.1 Add `app.feed.strategy` (`naive` | `timeline`) and route the existing feed endpoint through it; verify the existing naive feed integration tests pass with `naive` and with `timeline`.
- [x] 2.2 Implement rebuild-on-miss (sentinel, naive query for newest 300, bulk add, TTL 30 days); verify an integration test that flushes Valkey, reads the feed, and gets the same posts as the naive query (spec: Feed recovery after cache loss; Inactive user feed rebuilt on read).
- [x] 2.3 Implement timeline read + batch hydration filtered by current follow set and PUBLISHED status (hard-deleted posts drop out of the `id = ANY` join), with lazy `ZREM` and underfill refill (max 3 slices); verify integration tests for unfollow hiding, deleted post hiding, and a full page after filtering, plus a query-count assertion showing no N+1.
- [x] 2.4 Implement deep-page fallback to the naive query when the cursor passes the oldest timeline entry; verify an integration test paging 400 posts with page size 50 returns each post exactly once in order (spec: Feed pagination beyond cached window).
- [x] 2.5 Fall back to the naive query when Valkey is unreachable, with `feed_timeline_fallback_total`; verify a Testcontainers test that pauses the Valkey container and still gets a 200 feed response.

## 3. Fan-out and backfill jobs

- [x] 3.1 Extend the existing `post.published` handler to run fan-out before recording the upload-to-visible timer; verify an integration test that a published post's single `post.published` job delivers to followers and records the timer once, and a FAILED post triggers no delivery.
- [x] 3.2 Implement the fan-out step (skip missing or non-published posts, keyset follower batches of 1,000, pipelined insert-if-exists, author included); verify integration tests: active followers receive the post, followers without a timeline key get no key, and a forced failure after the first batch followed by retry leaves exactly one entry per follower and one timer sample (spec: Duplicate-free feed delivery).
- [x] 3.3 Add the after-commit own-timeline insert to the `post.process-media` publish step; verify an integration test where the author reads the feed immediately after publish (`post.published` job not yet claimed) and sees the post first (spec: Own post visible immediately).
- [x] 3.4 Enqueue `feed.backfill` on follow and implement its handler (20 most recent PUBLISHED posts, insert-if-exists); verify integration tests for follow backfill of a followee with 25 posts and for unfollow/re-follow without duplicates.
- [x] 3.5 Verify freshness end to end: integration test with api + worker running in-process, follower already active, post published, follower feed contains the post within 30 s (poll with timeout), and `feed_publish_to_timeline_seconds` recorded. Done as `FanoutIT.anActiveFollowerHasAPublishedPostWithinTheFreshnessBound` (worker in-process, real publish, follower timeline polled) plus the api-to-worker path in the Playwright test of 5.2: the two applications cannot share one test JVM.

## 4. Observability

- [x] 4.1 Add spans `feed.fanout` (child of the `post.published` job span), `feed.fanout.batch`, `feed.backfill`, `feed.timeline.read`, `feed.timeline.rebuild`, `feed.hydrate`, `feed.deep_page` with the attributes in design D9; verify a test with an in-memory span exporter that one trace contains create post -> `post.process-media` -> `post.published` -> `feed.fanout`.
- [x] 4.2 Add metrics from design D9 and a feed/fan-out row to the existing Grafana dashboard; verify the metrics appear on `/actuator/prometheus` (or OTLP test exporter) after the integration tests run. Metrics done and asserted in `FanoutIT` and `TimelineFeedIT` through the meter registry (no Prometheus endpoint yet); the Grafana row moved to `add-observability-baseline` task 4.7 (cloud work deferred).

## 5. Web and E2E

- [x] 5.1 Confirm the web feed needs no API change (types regenerated from OpenAPI produce no diff) and that a newly created post is shown after the post-creation flow navigates to the feed; verify with the existing Vitest feed tests.
- [x] 5.2 Add a Playwright E2E: user B follows user A, user A creates a post, user B's feed shows it within 30 s (reload polling), then user B unfollows and the post disappears on reload; verify it passes against the local compose stack.

## 6. Documentation

- [x] 6.1 Update `docs/architecture` with the timeline model, activity TTL, rebuild, fan-out job and strategy switch (diagram of publish -> fan-out -> read); verify the doc links from the README architecture section.

## 7. Integration check

- [x] 7.1 Run the `add-feed-load-tests` feed scenarios once with `strategy=timeline` in the local stack (small dataset) to confirm no errors and that rebuilds happen only on first read; verify k6 reports 0 failed requests. Moved to `measure-feed-and-media` task 1.5: the k6 scenarios come from `add-feed-load-tests` (#28), which is deferred with the cloud work. Rebuild-only-on-first-read is covered by `TimelineFeedIT.flushingTheTimelineRebuildsTheNaiveFeedAndOnlyOnTheFirstRead`.

## Workflow follow-up

- Archive the change after review (`openspec archive add-fanout-timelines`).
