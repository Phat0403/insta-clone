# Tasks

## 1. Buffered write path

- [ ] 1.1 Add `app.likes.buffered` (default true) and `app.likes.flush-interval` (default 5s) properties; verify a property-binding unit test.
- [ ] 1.2 Add the Lua script for `HINCRBY likes:pending` + `ZADD likes:touched` and call it after commit only when a like row was inserted or deleted; verify Testcontainers tests that a repeated like or unlike changes the pending delta once and that the `posts` row is not updated in the request.
- [ ] 1.3 Add the synchronous fallback when the Valkey call fails, with `likes_buffer_fallback_total`; verify a test that pauses the Valkey container, likes a post with 3 likes, and reads count 4 and liked state true (spec: Likes available without the buffer).
- [ ] 1.4 Verify liked state immediacy: integration test that like then immediate read returns liked true with the old count, and unlike then read returns liked false.

## 2. Flush job

- [ ] 2.1 Implement the flush job (advisory lock, `RENAME` swap, leftover `likes:flushing` first, batched `UPDATE ... FROM (VALUES ...)`, `DEL`); verify integration tests: 500 concurrent likes on one post converge to 500 within 10 s (spec: Burst of likes converges exactly), and two worker instances never both flush (lock test).
- [ ] 2.2 Add `likes_flush_duration_seconds`, `likes_pending_posts`, `likes_flush_age_seconds` and span `likes.flush`; verify they appear in the metrics endpoint and an in-memory span exporter after the flush test.

## 3. Reconciliation

- [ ] 3.1 Implement incremental reconciliation (touched window 20 min to 1 min ago, skip posts with pending deltas, fix mismatches, trim touched set); verify an integration test that simulates a crash after `UPDATE` and before `DEL` (double apply) and sees the count corrected by the next reconciliation run.
- [ ] 3.2 Implement loss detection via `likes:epoch` and full reconciliation in keyset batches, plus full reconciliation at worker startup; verify an integration test that likes posts, runs `FLUSHALL` before the flush, triggers the next flush cycle, and reads exact counts afterwards (spec: Like count recovery).
- [ ] 3.3 Add `likes_reconciled_total{mode}` and span `likes.reconcile`; verify the counter increments in the tests from 3.1 and 3.2.

## 4. Web

- [ ] 4.1 Ensure the like button uses an optimistic update (count +/- 1, toggled heart) and refetches without flicker; verify Vitest + Testing Library tests for like, unlike, and rollback on API error.
- [ ] 4.2 Add a Playwright E2E with two users: user A likes a post, user A sees the heart filled and count +1 immediately; user B reloads and sees the new count within 10 s (polling reload); verify it passes against the local compose stack.

## 5. Documentation

- [ ] 5.1 Document the buffered counter, flush, reconciliation and the 10 s / 15 min bounds in `docs/architecture` (likes section) and the rollback switch in the deploy runbook; verify the docs are linked from the README.

## 6. Integration check

- [ ] 6.1 Run the like scenario from `add-feed-load-tests` locally with `app.likes.buffered=false` then `true` on the same dataset and confirm 0 errors and that counts equal `count(*)` from the likes table after the run; verify with the k6 summary and a SQL check documented in the PR.

## Workflow follow-up

- Archive the change after review (`openspec archive add-buffered-like-counters`). The MODIFIED `Like count` delta applies only after `add-post-likes` is archived.
