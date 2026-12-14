# Runbook: media pipeline

How it works: `docs/architecture/media.md`. Job queue controls (dead jobs, requeue):
`docs/runbooks/job-queue.md`.

The worker's management port (8081 in the container) is reachable through an SSH tunnel to the VM
(`ssh -L 18081:localhost:8081 <user>@<vm>`, then `http://localhost:18081`). Locally it is not
published; run the requests inside the container:

```sh
docker compose -f deploy/compose.dev.yaml exec worker wget -qO- http://localhost:8081/actuator/mediabackfill
```

## Is processing healthy?

- `posts.upload_to_visible`: time from create to published; the target is p95 < 10 s.
- `media.process`: time per image (inside it `media.download`, `media.render`, `media.upload`).
- `jobs.oldest.age{type="post.process-media"}` and `jobs.dead{type="post.process-media"}` (job queue runbook).

```sql
-- Posts waiting longer than a minute (should be none)
SELECT id, author_id, created_at FROM posts
WHERE status = 'PROCESSING' AND created_at < now() - interval '1 minute' ORDER BY created_at;
-- Why posts failed recently
SELECT failure_reason, count(*) FROM posts WHERE status = 'FAILED' GROUP BY 1 ORDER BY 2 DESC;
```

## A post is stuck in PROCESSING

Its `post.process-media` job is pending (backlog), retrying (storage or libvips trouble: see
`last_error`), or dead. Once all attempts are used the post becomes FAILED by itself, so a post
that stays PROCESSING means the job is still pending or retrying.

```sql
SELECT id, state, attempts, run_at, left(last_error, 300) FROM jobs
WHERE type = 'post.process-media' AND (payload ->> 'postId')::bigint = <post id>;
```

Fix the cause, then requeue dead jobs of the type (job queue runbook). A FAILED post is final for
its author (they delete and post again); requeueing its job does not revive it.

## Backfill images from before the pipeline

Posts published before processing existed (and the synthetic dataset) serve their originals until
processed. The backfill enqueues one `post.process-media` job per such post, 1,000 per batch with
a 1 s pause (`app.media.processing.backfill-*`); posts stay visible throughout.

```sh
# progress: running, posts enqueued by this run, media still unprocessed
docker compose -f deploy/compose.dev.yaml exec worker wget -qO- http://localhost:8081/actuator/mediabackfill
# start (returns at once; a second start while running is refused)
docker compose -f deploy/compose.dev.yaml exec worker wget -qO- --post-data='' http://localhost:8081/actuator/mediabackfill
```

It is done when `unprocessedMedia` reaches 0 (images that cannot be processed become REJECTED and
keep being served as uploaded). Running it again only picks up what is still unprocessed.

## Rollout and rollback

Order: migration (expand only) -> worker -> api. The worker must be able to publish before the api
creates PROCESSING posts.

Rolling the api back to the previous image is safe for data: it ignores the new columns. While it
runs:

- new uploads go to the public bucket and new posts are PUBLISHED at once (the column default),
  served as uploaded, metadata included, like before the pipeline;
- PROCESSING posts created before the rollback are shown to everyone, with broken images (their
  originals are private) until the still-running worker publishes them, seconds later.

Keep the worker running, keep the rollback window short, and deploy forward again. Then run the
backfill: it processes the posts created during the rollback (published, unprocessed media).

The migration is never rolled back (no down migrations). A previous worker image has no handlers
for the new job types and marks them DEAD ("no handler for type"). After deploying a current
worker again, requeue them (job queue runbook): `post.process-media`, `post.published` and
`media.cleanup`. Posts whose processing job died meanwhile stay PROCESSING until then.

## Changing processing settings

Outputs are keyed by `ImagePipeline.VERSION`. After changing sizes or quality, bump it; new
uploads get new keys. To regenerate existing images, set their media back to unprocessed and run
the backfill (old-version outputs stay until their media rows are deleted):

```sql
UPDATE media SET processing_state = 'UNPROCESSED' WHERE processing_state = 'PROCESSED';
```

This only works for originals that still exist: post uploads are deleted after processing, so
reprocessing applies to public originals (pre-pipeline images, the synthetic pool).
