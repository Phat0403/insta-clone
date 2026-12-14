# Runbook: job queue

How jobs work: `docs/architecture/job-queue.md`.

## Where the controls are

The worker's only HTTP port is its management port (8081 in the container). It is never routed
by the reverse proxy and not published to the internet. Reach it through an SSH tunnel to the VM:

```sh
ssh -L 18081:localhost:8081 <user>@<vm>        # then use http://localhost:18081 below
```

Locally (`docker compose -f deploy/compose.dev.yaml --profile app up`) the worker's port is not
published either; run the same requests inside the container, for example
`docker compose -f deploy/compose.dev.yaml exec worker wget -qO- http://localhost:8081/actuator/jobs`.
Queue metrics are at `/actuator/metrics/jobs.backlog`, `jobs.oldest.age`, `jobs.dead`,
`jobs.executions` and `jobs.duration` on the same port.

## Is the queue healthy?

- `jobs.oldest.age{type}`: the queue lag. Above 30 s means work is piling up.
- `jobs.backlog{type}`: ready jobs waiting.
- `jobs.dead{type}`: jobs that gave up. Any value above 0 needs a look.
- `jobs.executions{outcome="failure"}` rising: handlers are failing and being retried.

Straight from the database:

```sql
SELECT type, state, count(*), min(run_at) FROM jobs GROUP BY type, state ORDER BY type, state;
SELECT id, type, attempts, left(last_error, 200) FROM jobs WHERE state = 'DEAD' ORDER BY finished_at DESC LIMIT 20;
```

## Dead jobs

List them (optionally for one type):

```sh
curl -s 'http://localhost:18081/actuator/jobs?type=media.process' | jq
```

Fix the cause first (a bug, a missing row, an outage), then requeue: the job goes back to pending
with attempts reset and runs again.

```sh
# one job
curl -s -X POST http://localhost:18081/actuator/jobs -H 'Content-Type: application/json' -d '{"id": "<job id>"}'
# every dead job of a type
curl -s -X POST http://localhost:18081/actuator/jobs -H 'Content-Type: application/json' -d '{"type": "media.process"}'
```

Dead jobs that should never run again can be deleted with SQL (`DELETE FROM jobs WHERE id = ...`).

## A job is stuck in RUNNING

Its worker died or the handler is slower than the lease. The lease sweeper returns it to pending
within 15 s after `lease_until`; nothing to do unless it keeps happening, in which case the type
needs a longer lease (set when enqueueing) or a faster handler.

## Stop processing for a while

Set `APP_JOBS_ENABLED=false` on the worker and restart it: it keeps running the periodic cleanup
tasks but claims no jobs. Jobs keep queueing up and run once it is turned back on.

## Check the queue end to end locally

Run api and worker with the extra profile `demo-jobs` (never in a deployed configuration), then:

```sh
curl -s -X POST 'http://localhost:8080/api/v1/demo/jobs?message=hi' -H "Authorization: Bearer <token>"
```

The worker logs `demo.echo job <id> (attempt 1): hi` with the same trace id as the api's log line
for the request.
