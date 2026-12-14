# Tasks

## 1. Schema and enqueue

- [x] 1.1 Add the Flyway migration for the `jobs` table, partial indexes and autovacuum settings (design D1); verify the api boots with `ddl-auto=validate` against Testcontainers Postgres and `\d jobs` shows the indexes.
- [x] 1.2 Implement `JobQueue.enqueue` in `common` with mandatory transaction and `traceparent`/`tracestate` capture; verify integration tests: commit -> pending job with traceparent of the active span, rollback -> no row, no transaction -> exception and no row.

## 2. Worker runner

- [x] 2.1 Implement the handler registry and `JobHandler`/`JobContext` types plus the claim statement and poll loop with virtual threads and the concurrency semaphore (D3); verify an integration test that a job enqueued and committed is handled within 5 seconds.
- [x] 2.2 Implement completion with lease-token check, retry scheduling with backoff and jitter, permanent failure and unknown-type dead-lettering (D4); verify integration tests for each outcome, including that delays grow per attempt and stay >= base.
- [x] 2.3 Implement the lease sweeper (D5); verify a test that claims a job with a 2 s lease without completing it, then sees it re-claimed with attempts 2, and that a late completion by the first holder updates 0 rows.
- [x] 2.4 Add a concurrency test: 4 runner instances against one database process 1,000 jobs with a counting handler; verify every job is handled exactly once and all end `SUCCEEDED`.
- [x] 2.5 Implement graceful shutdown (stop polling, wait for in-flight up to a grace period); verify a test that a job in flight at shutdown completes and nothing new is claimed.

## 3. Contracts and tracing

- [x] 3.1 Implement the `IdempotentHandlerContract` test helper (run twice, compare snapshots) and document the handler contract in `docs/architecture/job-queue.md`; verify a sample idempotent test handler passes and a deliberately non-idempotent one fails the helper.
- [x] 3.2 Restore trace context in the worker as a CONSUMER span parented by the stored context, with MDC ids (D7); verify a test with an in-memory span exporter that a request span, its job span and a chained follow-up job span share one trace id with correct parentage.

## 4. Metrics, operations, retention

- [x] 4.1 Add the backlog, oldest-age and dead gauges, execution counters and duration timer (D8); verify a test that seeds 100 ready jobs with the oldest 40 s old and reads the gauges from the meter registry, and that failures/dead increment the counters.
- [x] 4.2 Add the actuator `jobs` endpoint on the localhost-bound management port (list dead, requeue by id/type) and `docs/runbooks/job-queue.md`; verify a test that a requeued dead job runs again with attempts reset and that the endpoint is not on the public port.
- [x] 4.3 Add the daily retention cleanup of succeeded jobs older than 7 days in batches; verify a test that old succeeded rows are deleted and dead rows of the same age remain.
- Moved: the Grafana dashboard panels for the queue (backlog, lag, executions by outcome, dead) are task 4.5 of `add-observability-baseline`, which owns the collector and the dashboards (deferred with the rest of the infrastructure).

## 5. Integration check

- [x] 5.1 Run api and worker locally with docker compose and a `demo-jobs` Spring profile that registers a sample handler and an endpoint enqueuing it; trigger it once and confirm the request's and the job's log lines share one trace id and the worker exposes non-zero queue metrics; confirm CI is green and the `demo-jobs` profile is not active in any deployed configuration. (Seeing the trace in Grafana Cloud is task 4.5 of `add-observability-baseline`.)

## Workflow follow-up

- Archive the change after review (`openspec archive add-outbox-job-queue`).
