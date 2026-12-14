# Tasks

## 1. Classification

- [x] 1.1 Add Flyway migration for `users.pull_author` (default false) and its partial index; verify the migration test boots with `ddl-auto=validate` and the previous image's tests still pass against the migrated schema.
- [x] 1.2 Add `app.feed.celebrity-threshold` (default 10000) and `app.feed.reclassify-interval` (default 5m) configuration properties; verify a unit test of property binding defaults and overrides.
- [x] 1.3 Implement the scheduled reclassification job (promote at >= T, demote below 0.9 T, demote enqueues `feed.backfill_author` in the same transaction); verify integration tests for promote, demote, and an author oscillating between 9,950 and 10,050 changing mode at most once.

## 2. Write side

- [x] 2.1 Make the `post.published` fan-out step skip follower delivery for pull authors and write `ap:{author}` plus the author's own timeline; verify an integration test with a 150-follower author and threshold 100: no follower timeline gets the post, `feed_fanout_skipped_total` increments, author sees own post.
- [x] 2.2 Implement the `ap:{a}` store (cap 300, rebuild on miss with sentinel); verify a Testcontainers test that flushing Valkey and reading rebuilds the same 300 newest posts from Postgres.
- [x] 2.3 Implement `feed.backfill_author` (20 most recent posts to active followers, delete `ap:{a}`); verify an integration test of downward crossing: followers' feeds contain the 20 most recent posts exactly once afterwards and new posts are pushed.

## 3. Read side merge

- [x] 3.1 Implement the per-reader pull set (query + 60 s cache invalidated on that user's follow/unfollow); verify integration tests that following a pull author shows their posts on the very next read and unfollowing hides them.
- [x] 3.2 Implement the k-way merge with dedupe, strict cursor predicate, hydration filter and refill; verify unit tests of the merge on in-memory sources (interleaving, duplicates across sources, equal scores tie-broken by id).
- [x] 3.3 Add a property-style integration test that pages through a merged feed (regular + pull authors, page sizes 1, 20, 50) and asserts the concatenation equals the naive query result exactly once each; verify it also passes when a pull author publishes between page requests (new post absent from later pages).
- [x] 3.4 Add the > 100 pull authors guard using one Postgres query; verify an integration test with threshold lowered so a reader follows 120 pull authors returns the same page as the Valkey path.
- [x] 3.5 Verify upward crossing end to end: author pushed while regular, promoted, publishes again; follower feed contains all posts exactly once in order.

## 4. Observability and docs

- [x] 4.1 Add spans `feed.merge`, `feed.reclassify`, `feed.backfill_author` and metrics from design D7; verify with an in-memory span exporter test and the metrics endpoint after tests. Worker spans checked with the in-memory exporter (`PullAuthorsIT`); `feed.merge` (api, no exporter in its tests) and the metrics through the meter registry in `CelebrityFeedIT`/`PullAuthorsIT`, as there is no Prometheus endpoint yet.
- [x] 4.2 Update `docs/architecture` feed section with the hybrid model, threshold, hysteresis, merge and cursor argument; verify the doc renders and is linked from the README.

## 5. Web and E2E

- [x] 5.1 Add a Playwright E2E with a seeded pull author (threshold lowered via test config): user follows them, sees their posts at the top on next load, scrolls (infinite scroll) through the merged feed without duplicate post cards; verify it passes against the local compose stack.

## 6. Integration check

- [x] 6.1 Run the celebrity-post k6 scenario from `add-feed-load-tests` locally before and after enabling the threshold to confirm per-post fan-out writes drop to zero for pull authors and feed reads have 0 errors; verify from the k6 summary and `feed_fanout_entries_total`. Moved to `measure-feed-and-media` task 1.6: the k6 scenarios come from the deferred `add-feed-load-tests` (#28). Zero follower writes for a pull author's post are asserted in `PullAuthorsIT` (`feed.fanout.entries` unchanged, `feed.fanout.skipped` +1).

## Workflow follow-up

- Archive the change after review (`openspec archive add-celebrity-pull-merge`).
