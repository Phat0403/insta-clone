# Tasks

## 1. Buffered write path

- [x] 1.1 Add `app.likes.buffered` (default true) and `app.likes.flush-interval` (default 5s) properties; verify a property-binding unit test.
- [x] 1.2 Add the Lua script for `HINCRBY likes:pending` + `ZADD likes:touched` and call it after commit only when a like row was inserted or deleted; verify Testcontainers tests that a repeated like or unlike changes the pending delta once and that the `posts` row is not updated in the request.
- [x] 1.3 Add the synchronous fallback when the Valkey call fails, with `likes_buffer_fallback_total`; verify a test that pauses the Valkey container, likes a post with 3 likes, and reads count 4 and liked state true (spec: Likes available without the buffer).
- [x] 1.4 Verify liked state immediacy: integration test that like then immediate read returns liked true with the old count, and unlike then read returns liked false.

## 2. Flush job

- [x] 2.1 Implement the flush job (advisory lock, `RENAME` swap, leftover `likes:flushing` first, batched `UPDATE ... FROM (VALUES ...)`, `DEL`); verify integration tests: 500 concurrent likes on one post converge to 500 within 10 s (spec: Burst of likes converges exactly), and two worker instances never both flush (lock test). The `DEL` runs inside the locked transaction, before the commit (design note).
- [x] 2.2 Add `likes_flush_duration_seconds`, `likes_pending_posts`, `likes_flush_age_seconds` and span `likes.flush`; verify they appear in the metrics endpoint and an in-memory span exporter after the flush test. Checked through the meter registry (timer `likes.flush`, gauges `likes.pending_posts`, `likes.flush_age`) and the in-memory exporter in `LikeCountersIT`.

## 3. Reconciliation

- [x] 3.1 Implement incremental reconciliation (touched window 20 min to 1 min ago, skip posts with pending deltas, fix mismatches, trim touched set); verify an integration test that simulates a crash after `UPDATE` and before `DEL` (double apply) and sees the count corrected by the next reconciliation run.
- [x] 3.2 Implement loss detection via `likes:epoch` and full reconciliation in keyset batches, plus full reconciliation at worker startup; verify an integration test that likes posts, runs `FLUSHALL` before the flush, triggers the next flush cycle, and reads exact counts afterwards (spec: Like count recovery).
- [x] 3.3 Add `likes_reconciled_total{mode}` and span `likes.reconcile`; verify the counter increments in the tests from 3.1 and 3.2.

## 4. Web

- [x] 4.1 Ensure the like button uses an optimistic update (count +/- 1, toggled heart) and refetches without flicker; verify Vitest + Testing Library tests for like, unlike, and rollback on API error. Already in place since `add-post-likes` (`posts.test.tsx` "like button": optimistic like, unlike with rollback on error, newest click wins); no refetch after success, and the response's count includes buffered changes, so it does not jump back.
- [x] 4.2 Add a Playwright E2E with two users: user A likes a post, user A sees the heart filled and count +1 immediately; user B reloads and sees the new count within 10 s (polling reload); verify it passes against the local compose stack.

## 5. Documentation

- [x] 5.1 Document the buffered counter, flush, reconciliation and the 10 s / 15 min bounds in `docs/architecture` (likes section) and the rollback switch in the deploy runbook; verify the docs are linked from the README. Likes section in `docs/architecture/counters.md`; the rollback switch in `docs/runbooks/likes.md` (the deploy runbook arrives with `add-continuous-deployment`).

## 6. Integration check

- [x] 6.1 Run the like scenario from `add-feed-load-tests` locally with `app.likes.buffered=false` then `true` on the same dataset and confirm 0 errors and that counts equal `count(*)` from the likes table after the run; verify with the k6 summary and a SQL check documented in the PR. Covered by `measure-feed-and-media` task 1.2 (like scenario with both settings), as the k6 scenarios come from the deferred `add-feed-load-tests` (#28); the SQL check is in `docs/runbooks/likes.md`.

## Workflow follow-up

- Archive the change after review (`openspec archive add-buffered-like-counters`). The MODIFIED `Like count` delta applies only after `add-post-likes` is archived.
