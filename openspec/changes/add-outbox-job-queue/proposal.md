# Proposal

## Why

Media processing (change 18) and fan-out (change 19) must run after a request commits, survive crashes and retry safely. Doing that with in-process async calls loses work on restart, and publishing to an external broker after commit can lose or duplicate messages. A transactional outbox in Postgres, used directly as the job queue, gives atomic enqueue with the domain change and is enough for the ~460 jobs/s peak in the capacity model without adding Kafka/Pub/Sub/RabbitMQ.

## What Changes

- New `jobs` table (Flyway migration) acting as outbox and queue: job type, JSON payload, state, attempts, next-run time, lease expiry, last error, stored `traceparent`, timestamps.
- An enqueue API in `common` that inserts a job in the caller's current transaction (no transaction -> error).
- A job runner in the `worker` deployable: claims ready jobs with `FOR UPDATE SKIP LOCKED` in small batches, leases them, dispatches by type to registered handlers, marks success, retries failures with exponential backoff and jitter, moves jobs to a `DEAD` state after max attempts, and reclaims jobs whose lease expired (crashed worker).
- At-least-once delivery with an explicit idempotent-handler contract and a reusable contract test helper every handler must pass.
- Trace context propagation: `traceparent` captured at enqueue and restored as the parent of the handler span.
- Metrics: backlog size, oldest ready job age (lag), processed/failed counters, dead jobs, by job type; plus an operator action to requeue dead jobs and retention cleanup of finished jobs.

## Capabilities

### New Capabilities
- `job-queue`: durable background jobs enqueued atomically with domain changes, claimed safely by concurrent workers, retried, dead-lettered, traced and observable.

### Modified Capabilities
- None.

## Impact

- Code: `common` (enqueue API, job model), `worker` (runner, handler registry, metrics, cleanup, operator endpoint), new migration in `backend/api/src/main/resources/db/migration`. No public API or web changes.
- Database: one new table with two partial indexes; extra write per enqueuing transaction.
- Depends on earlier changes: `add-observability-baseline` (OTel tracing, Micrometer metrics export, JSON logs with trace ids), `add-photo-posts` (first producer context and the posts schema the next consumer uses). Also relies on `bootstrap-project-skeleton` (worker deployable).
- Consumed by: `add-media-processing-pipeline`, `add-fanout-timelines`, `add-slo-alerts` (queue lag SLO).
