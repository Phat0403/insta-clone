# Design

## Context

See proposal.md - Why. The backend is a modular monolith with two deployables (`api`, `worker`) sharing `common` and one Postgres. Observability (change 5) provides Micrometer Tracing with the OTel bridge, OTLP export through the collector, and JSON logs with `trace_id`/`span_id`. Load target from the capacity model: ~2 posts/s peak producing media and fan-out jobs; ~460 timeline inserts/s happen inside fan-out handlers, not as one job each. SLO later (change 23): queue lag < 30 s.

## Goals / Non-Goals

**Goals:**
- Atomic enqueue, at-least-once execution, no double concurrent execution, crash recovery, bounded retries, dead-lettering.
- Trace continuity request -> job -> follow-up job.
- Metrics enough for the lag SLO and alerting later.

**Non-Goals:**
- Strict ordering, priorities, cron scheduling (Spring `@Scheduled` stays for periodic tasks), exactly-once side effects outside Postgres.
- An external broker (Kafka/Pub/Sub/RabbitMQ); revisit only if measured backlog/lag demands it.
- Concrete production job types (first one arrives with change 18).

## Decisions

### D1. Table `jobs` (outbox = queue)
Columns: `id bigint` (TSID, also the stable dedup identifier), `type text`, `payload jsonb` (IDs only, <= 64 KB), `state text` (`PENDING|RUNNING|SUCCEEDED|DEAD`), `attempts int`, `max_attempts int`, `run_at timestamptz`, `lease_token uuid null`, `lease_until timestamptz null`, `last_error text null` (truncated 4 KB), `traceparent text null`, `tracestate text null`, `created_at`, `updated_at`, `finished_at null`.
Indexes: partial `(run_at) WHERE state='PENDING'`; partial `(lease_until) WHERE state='RUNNING'`; `(type, state)` for metrics/requeue. Table-level autovacuum tuned (`autovacuum_vacuum_scale_factor=0.02`) because of high update churn.
- Alternative: separate outbox + relay into a queue table. Rejected: two hops, same guarantees, more code.

### D2. Enqueue
`JobQueue.enqueue(type, payload, options)` in `common`, `@Transactional(propagation = MANDATORY)` so a missing transaction throws. Captures the current W3C trace context via the OTel propagator into `traceparent`/`tracestate`. Options: `delay`, `maxAttempts` (default 10), per-type lease.

### D3. Claiming (worker)
Single statement, short transaction committed immediately so no row lock is held during handler execution:
```sql
UPDATE jobs SET state='RUNNING', attempts=attempts+1, lease_token=:token,
       lease_until=now()+:lease, updated_at=now()
WHERE id IN (SELECT id FROM jobs WHERE state='PENDING' AND run_at<=now()
             ORDER BY run_at LIMIT :batch FOR UPDATE SKIP LOCKED)
RETURNING *;
```
- Attempts increment at claim, so a crashed execution counts as an attempt.
- Poll loop: batch 10; if a batch came back full, poll again immediately; otherwise sleep 500 ms (meets the 5 s pickup requirement with margin). Handlers run on virtual threads, bounded by a global semaphore (default 16) and optional per-type limits.
- Alternative: `LISTEN/NOTIFY` wake-ups. Deferred: polling at 2 req/s idle is cheap; can be added without spec changes.
- Alternative: advisory locks. Rejected: SKIP LOCKED is simpler and standard.

### D4. Completion, retry, dead
- Success: `UPDATE ... SET state='SUCCEEDED', finished_at=now() WHERE id=:id AND lease_token=:token`. 0 rows = lease lost -> log and drop (late completion rejected).
- Handlers that write Postgres can run their writes and the completion in one transaction via a provided helper, so DB effects plus completion commit together; external effects (object storage, Valkey) remain at-least-once and must be idempotent.
- Failure: if `attempts >= max_attempts` or the handler threw `PermanentJobFailure` -> `DEAD`; else `PENDING` with `run_at = now() + min(cap, base * 2^(attempts-1)) * (1 + U[0, 0.25))`, base 2 s, cap 10 min. Additive jitter keeps every delay >= base and strictly growing until the cap.
- Unknown type -> `DEAD` with reason `no handler for type X`.

### D5. Lease expiry
Default lease 5 min, overridable per type (media processing will set its own). A sweeper every 15 s: `RUNNING AND lease_until < now()` -> `PENDING` with backoff, or `DEAD` if attempts exhausted, clearing `lease_token`. No heartbeats in v1: handlers must finish well within their lease; types that may run long set a longer lease.
- Alternative: heartbeat lease extension. Deferred: more moving parts; not needed for jobs measured in seconds.

### D6. Handler contract
`JobHandler<P>` with `type()`, payload class, and `handle(JobContext, P)`. `JobContext` exposes job id (dedup key), attempt, `isLastAttempt()` (so a handler can record a final domain failure before the job goes DEAD), and trace info. Contract test helper `IdempotentHandlerContract` runs a handler twice on the same job and asserts equal resulting state via a handler-supplied snapshot function; every handler test in later changes must use it.

### D7. Tracing
On execution, extract the stored context and start a CONSUMER span `job <type>` with it as parent, attributes `job.id`, `job.type`, `job.attempt`. MDC gets `trace_id`/`span_id`. Jobs enqueued inside the handler capture this span's context, so chains stay in one trace.

### D8. Metrics (Micrometer, exported via the collector)
- Gauges refreshed every 15 s from one aggregate query: `jobs.backlog{type}` (PENDING and `run_at<=now()`), `jobs.oldest.age.seconds{type}` (`now()-min(run_at)` over the same set), `jobs.dead{type}`.
- Counters: `jobs.executions{type,outcome=success|failure|dead}`; timer `jobs.duration{type}`.

### D9. Operator actions and retention
- Spring Boot Actuator custom endpoint `jobs` on the worker's management port, bound to localhost and not routed by Caddy: list dead jobs, requeue by id, requeue all dead of a type (sets `PENDING`, `attempts=0`, `run_at=now()`). Accessed through SSH tunnel; documented in `docs/runbooks/job-queue.md`.
- Retention: daily job deletes `SUCCEEDED` older than 7 days in batches of 10k.

### D10. Implementation notes
- Observability (change 5) is deferred with the infrastructure, so this change adds the Micrometer Tracing OpenTelemetry bridge (no exporter, sampling 1.0) and the trace capture/restore helper (`common/jobs/TraceContexts`, which was task 3.1 of `add-observability-baseline`). Spans exist and propagate; export, collector and the Grafana panels (moved to that change's task 4.5) come later.
- `JobQueue` carries `@Transactional(propagation = MANDATORY)` on the class: on a single method, the other overload calling it bypassed the proxy and enqueued without a transaction (caught by the no-transaction test).
- The lease length is stored per job (`lease_seconds`, from `Options.lease` at enqueue) so one claim statement can lease mixed types; the sweeper reschedules after the base delay without jitter.
- Handlers run in a transaction with the completion by default (`JobHandler.transactional()`); a lost lease rolls their writes back. Non-transactional handlers (slow external work) opt out.
- The operator endpoint is on the worker, whose only port is the internal management port; an API test asserts the API exposes neither it nor the demo endpoint. The `demo-jobs` profile exists only for the local end-to-end check.
- Worker tests run with `app.jobs.enabled=false` (Failsafe system property) and start runners explicitly, because cached test contexts keep their runners polling the shared database.

## Risks / Trade-offs

- [Handler longer than lease -> duplicate concurrent execution] -> per-type lease, timer metric on duration, idempotent handlers; heartbeats if ever needed.
- [Table bloat from updates/deletes] -> autovacuum tuning, batched retention deletes, payloads small.
- [Polling load on Postgres with several workers] -> partial index makes empty polls index-only and cheap; 500 ms idle interval.
- [Hot loop on failures] -> backoff with cap and max attempts; dead state stops retries.
- [Clock skew] -> all time comparisons use database `now()`, never app clocks.

## Migration Plan

Additive Flyway migration (new table only), applied before rollout as usual; old api/worker images ignore it. Rollback = deploy previous images; the table stays empty/unused.
