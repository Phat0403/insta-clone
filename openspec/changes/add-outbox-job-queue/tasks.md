# Tasks

## 1. Schema and enqueue

- [ ] 1.1 Add the Flyway migration for the `jobs` table, partial indexes and autovacuum settings (design D1); verify the api boots with `ddl-auto=validate` against Testcontainers Postgres and `\d jobs` shows the indexes.
- [ ] 1.2 Implement `JobQueue.enqueue` in `common` with mandatory transaction and `traceparent`/`tracestate` capture; verify integration tests: commit -> pending job with traceparent of the active span, rollback -> no row, no transaction -> exception and no row.

## 2. Worker runner

- [ ] 2.1 Implement the handler registry and `JobHandler`/`JobContext` types plus the claim statement and poll loop with virtual threads and the concurrency semaphore (D3); verify an integration test that a job enqueued and committed is handled within 5 seconds.
- [ ] 2.2 Implement completion with lease-token check, retry scheduling with backoff and jitter, permanent failure and unknown-type dead-lettering (D4); verify integration tests for each outcome, including that delays grow per attempt and stay >= base.
- [ ] 2.3 Implement the lease sweeper (D5); verify a test that claims a job with a 2 s lease without completing it, then sees it re-claimed with attempts 2, and that a late completion by the first holder updates 0 rows.
- [ ] 2.4 Add a concurrency test: 4 runner instances against one database process 1,000 jobs with a counting handler; verify every job is handled exactly once and all end `SUCCEEDED`.
- [ ] 2.5 Implement graceful shutdown (stop polling, wait for in-flight up to a grace period); verify a test that a job in flight at shutdown completes and nothing new is claimed.

## 3. Contracts and tracing

- [ ] 3.1 Implement the `IdempotentHandlerContract` test helper (run twice, compare snapshots) and document the handler contract in `docs/architecture/job-queue.md`; verify a sample idempotent test handler passes and a deliberately non-idempotent one fails the helper.
- [ ] 3.2 Restore trace context in the worker as a CONSUMER span parented by the stored context, with MDC ids (D7); verify a test with an in-memory span exporter that a request span, its job span and a chained follow-up job span share one trace id with correct parentage.

## 4. Metrics, operations, retention

- [ ] 4.1 Add the backlog, oldest-age and dead gauges, execution counters and duration timer (D8); verify a test that seeds 100 ready jobs with the oldest 40 s old and reads the gauges from the meter registry, and that failures/dead increment the counters.
- [ ] 4.2 Add the actuator `jobs` endpoint on the localhost-bound management port (list dead, requeue by id/type) and `docs/runbooks/job-queue.md`; verify a test that a requeued dead job runs again with attempts reset and that the endpoint is not on the public port.
- [ ] 4.3 Add the daily retention cleanup of succeeded jobs older than 7 days in batches; verify a test that old succeeded rows are deleted and dead rows of the same age remain.
- [ ] 4.4 Add a Grafana dashboard panel set (backlog, lag, executions by outcome, dead) to the observability dashboards as code; verify the panels show data from a local run with the collector.

## 5. Integration check

- [ ] 5.1 Run api, worker and the OTel collector locally with docker compose and a `demo-jobs` Spring profile that registers a sample handler and an endpoint enqueuing it; trigger it once and confirm in Grafana Cloud one trace containing the request and job spans and non-zero queue metrics; confirm CI is green and the `demo-jobs` profile is not active in any deployed configuration.

## Workflow follow-up

- Archive the change after review (`openspec archive add-outbox-job-queue`).
