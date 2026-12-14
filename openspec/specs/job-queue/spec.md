# job-queue Specification

## Purpose

Run background work reliably after domain changes commit: jobs are recorded atomically with the change that causes them, executed at least once by worker instances, retried with backoff, parked when they keep failing, and observable through traces and metrics.

## Requirements

### Requirement: Atomic enqueue
A job SHALL be recorded in the same database transaction as the domain change that requests it: if the transaction commits the job exists, and if it rolls back the job does not. Enqueueing outside a transaction SHALL be rejected.

#### Scenario: Commit records the job
- **WHEN** a domain change enqueues a job and its transaction commits
- **THEN** the job exists in the pending state and becomes eligible for execution

#### Scenario: Rollback discards the job
- **WHEN** a domain change enqueues a job and its transaction rolls back
- **THEN** no job exists and no handler ever runs for it

#### Scenario: No transaction
- **WHEN** code tries to enqueue a job with no active transaction
- **THEN** the enqueue fails with an error and no job is recorded

### Requirement: Exclusive claiming
At any moment a job SHALL be held by at most one worker. Concurrent workers SHALL claim different ready jobs without blocking on each other's claims.

#### Scenario: Concurrent workers
- **WHEN** 4 workers process 1,000 ready jobs concurrently and no handler fails
- **THEN** every job's handler completes exactly once and all jobs end in the succeeded state

### Requirement: Prompt execution
A ready job SHALL start executing within 5 seconds when workers are idle and running.

#### Scenario: Idle worker picks up a new job
- **WHEN** a job is enqueued and committed while the worker has no other work
- **THEN** its handler starts within 5 seconds

### Requirement: Retry with exponential backoff
When a handler fails, the job SHALL be scheduled again after a delay that grows exponentially with the attempt number, includes random jitter and is capped, and the failure reason SHALL be recorded on the job.

#### Scenario: Failure is retried later
- **WHEN** a handler fails on attempt 1
- **THEN** the job returns to pending with attempts 1, the error recorded, and a next run time at least the base delay in the future

#### Scenario: Delay grows
- **WHEN** a handler fails on attempts 1, 2 and 3
- **THEN** the scheduled delay after each failure is larger than the previous one until the cap is reached

### Requirement: Dead jobs
A job that fails its maximum number of attempts, or whose handler signals a permanent failure, or whose type has no registered handler SHALL move to a dead state, SHALL NOT be retried automatically, and SHALL be retained with its last error.

#### Scenario: Attempts exhausted
- **WHEN** a job with a maximum of 3 attempts fails 3 times
- **THEN** it is in the dead state with its last error and is never claimed again automatically

#### Scenario: Permanent failure
- **WHEN** a handler reports a permanent failure on attempt 1
- **THEN** the job moves to the dead state without further attempts

#### Scenario: Unknown job type
- **WHEN** a job with a type that no handler is registered for is claimed
- **THEN** it moves to the dead state with a reason naming the unknown type

### Requirement: Requeue dead jobs
An operator SHALL be able to requeue a dead job or all dead jobs of a type through an action not reachable from the public internet; a requeued job SHALL be pending with its attempts reset.

#### Scenario: Requeue one job
- **WHEN** an operator requeues a dead job
- **THEN** the job is pending with zero attempts and is executed again

### Requirement: Lease expiry recovers crashed work
A claimed job SHALL carry a lease with a configurable duration; if the lease expires before the job is completed (for example the worker crashed), the job SHALL become claimable again and the lost execution SHALL count as an attempt.

#### Scenario: Worker crash
- **WHEN** a worker claims a job and is killed before completing it
- **THEN** after the lease expires another worker claims and completes the job, and the job shows attempts 2

#### Scenario: Late completion after lease loss
- **WHEN** a worker whose lease expired and whose job was re-claimed tries to complete the job
- **THEN** its completion is rejected and the job state reflects only the current holder

### Requirement: At-least-once delivery and idempotent handlers
The queue SHALL deliver each job at least once and MAY deliver it more than once; every job handler MUST be idempotent, so that executing the same job twice leaves the same observable result as executing it once. Each job SHALL expose a stable identifier handlers can use for deduplication.

#### Scenario: Duplicate execution is harmless
- **WHEN** a handler is executed twice for the same job
- **THEN** the resulting domain state equals the state after a single execution

### Requirement: Trace context across the async boundary
The queue SHALL store the trace context active when a job is enqueued and SHALL execute the handler inside a span whose parent is that stored context, so a single trace spans the request and its background jobs, including jobs enqueued by other jobs.

#### Scenario: One trace from request to job
- **WHEN** an HTTP request enqueues a job and the worker executes it
- **THEN** the handler span has the same trace id as the request and is a descendant of the request span

#### Scenario: Chained jobs keep the trace
- **WHEN** a handler enqueues a follow-up job that is then executed
- **THEN** the follow-up job's handler span has the same trace id as the original request

### Requirement: Queue metrics
The worker SHALL publish, per job type: the number of ready pending jobs (backlog), the age of the oldest ready pending job (lag), counts of succeeded and failed executions, and the number of dead jobs.

#### Scenario: Backlog and lag visible
- **WHEN** 100 jobs of one type are pending and ready and the oldest became ready 40 seconds ago
- **THEN** the metrics report a backlog of 100 and an oldest-job age of about 40 seconds for that type

#### Scenario: Failures and dead counted
- **WHEN** a handler fails twice and the job then becomes dead
- **THEN** the failed-execution count increases by the number of failed attempts and the dead-job metric increases by 1

### Requirement: Finished job retention
Succeeded jobs SHALL be deleted after a configurable retention period (default 7 days); dead jobs SHALL be kept until requeued or deleted by an operator.

#### Scenario: Old succeeded jobs purged
- **WHEN** the retention cleanup runs and a job succeeded more than 7 days ago
- **THEN** that job no longer exists while dead jobs of the same age remain

### Requirement: Graceful worker shutdown
On shutdown a worker SHALL stop claiming new jobs and SHALL let in-flight handlers finish within a grace period; jobs not finished by then SHALL be recovered through lease expiry.

#### Scenario: Shutdown during work
- **WHEN** a worker receives a shutdown signal while executing a job that finishes within the grace period
- **THEN** the job is completed as succeeded and no new job is claimed by that worker
