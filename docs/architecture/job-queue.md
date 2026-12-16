# Job queue

Background work (media processing, timeline fan-out, ...) runs as jobs. A job is a row in the
`jobs` table, written **in the same transaction** as the change that needs it, so a committed
change always has its job and a rolled-back one never does: the table is both the transactional
outbox and the queue. The worker claims and runs jobs; there is no external broker. The behaviour
contract is `openspec/specs/job-queue/spec.md`.

```mermaid
stateDiagram-v2
    [*] --> PENDING: enqueue (caller's transaction)
    PENDING --> RUNNING: claim (attempts + 1, lease)
    RUNNING --> SUCCEEDED: handler done, lease still ours
    RUNNING --> PENDING: failure, attempts left (backoff)
    RUNNING --> PENDING: lease expired (worker died)
    RUNNING --> DEAD: permanent failure, no attempts left, or unknown type
    DEAD --> PENDING: operator requeue (attempts reset)
    SUCCEEDED --> [*]: deleted after 7 days
```

## Enqueue

```java
@Transactional
public void publish(...) {
    // ... write the post ...
    jobs.enqueue("media.process", new ProcessMedia(mediaId));
}
```

`JobQueue.enqueue(type, payload[, options])` (in `common`) requires a transaction and throws
without one. The payload is JSON with **ids only** (at most 64 KB): handlers read current data
when they run. Options: `delay`, `maxAttempts` (default 10), `lease` (default 5 minutes; how long
one execution may take before the job is considered lost). The current trace context is stored
with the job (`traceparent`, `tracestate`).

## Writing a handler

```java
@Component
class ProcessMediaHandler implements JobHandler<ProcessMedia> {
    public String type() { return "media.process"; }
    public Class<ProcessMedia> payloadType() { return ProcessMedia.class; }
    public void handle(JobContext context, ProcessMedia payload) { ... }
}
```

The contract:

- **Idempotent.** Delivery is at least once: a crash after the work but before completion, or an
  expired lease, runs the job again. Running it twice must leave the same state as once. Use
  upserts, "already done" checks, or `context.jobId()` as a deduplication key. Every handler test
  must call `IdempotentHandlerContract.assertIdempotent(handler, context, payload, snapshot)`
  (worker test sources), which runs the handler twice and compares the snapshots.
- **Failures.** Any exception is retried after `2 s * 2^(attempt-1)`, capped at 10 minutes, plus
  0-25% jitter (so delays never go below 2 s and grow until the cap). Throw `PermanentJobFailure`
  when retrying cannot help (the row is gone, the input is invalid): the job goes dead at once.
  `context.isLastAttempt()` tells a handler that a failure now is final, so it can record a
  domain-level failure first.
- **Transactions.** By default the handler runs in a transaction together with the job's
  completion: its database writes commit only if the job is marked succeeded, and roll back if the
  lease was lost meanwhile. A handler that does slow work outside Postgres (downloading and
  resizing images) returns `false` from `transactional()` and keeps its own transactions short;
  its external effects (object storage, Valkey) must be idempotent anyway.
- **Within the lease.** A handler must finish well within its lease; long-running types set a
  longer lease when enqueueing. There are no heartbeats.
- **Enqueueing more jobs** from a handler is fine (same transaction rules); the new job continues
  the same trace.

## How it runs

- **Claiming** is one short statement: `UPDATE ... WHERE id IN (SELECT ... WHERE state = 'PENDING'
  AND run_at <= now() ORDER BY run_at LIMIT n FOR UPDATE SKIP LOCKED)`. Concurrent workers take
  different rows without waiting for each other, and nothing stays locked while handlers run. The
  attempt counter increases at claim time, so an execution that crashes still counts.
- **Runner:** one polling thread per worker claims up to 10 jobs; a full batch polls again at once,
  otherwise it sleeps 500 ms (a new job starts within about a second when idle). Handlers run on
  virtual threads, at most 16 at once (`app.jobs.concurrency`).
- **Completion** checks the lease token: a worker whose lease expired and whose job was claimed
  again cannot complete it.
- **Lease sweeper** (every 15 s): running jobs past their lease go back to pending (or dead when out
  of attempts).
- **Shutdown:** the worker stops claiming, lets running handlers finish for up to 30 s
  (`app.jobs.shutdown-grace`); anything still running comes back through lease expiry.
- **Retention:** succeeded jobs are deleted after 7 days (daily, 10,000 rows per batch); dead jobs
  stay until an operator requeues or deletes them.
- All times are the database's `now()`; application clocks never decide anything.

## Tracing

The worker runs each job in a CONSUMER span named `job <type>` (attributes `job.id`, `job.type`,
`job.attempt`) whose parent is the stored context, so one trace covers the request, its job, and
any job that job enqueues. Log lines carry the trace and span ids. Export to Grafana Cloud and the
propagation contract: [observability](../observability.md#asynchronous-work-the-trace-propagation-contract).

## Metrics

| Metric | Tags | Meaning |
|---|---|---|
| `jobs.backlog` | `type` | pending jobs that are ready to run |
| `jobs.oldest.age` (seconds) | `type` | how long the oldest ready job has waited: the queue lag the SLO watches |
| `jobs.dead` | `type` | dead jobs waiting for an operator |
| `jobs.executions` | `type`, `outcome` = `success`, `failure`, `dead` | executions; `failure` means retried |
| `jobs.duration` | `type` | handler time |

The gauges come from one aggregate query every 15 s. Operator actions: see
`docs/runbooks/job-queue.md`.
