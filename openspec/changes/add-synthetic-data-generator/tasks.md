# Tasks

## 1. Module setup and safeguards

- [ ] 1.1 Add Maven module `backend/datagen` (Spring Boot, non-web, depends on `common`, PgJDBC, AWS SDK v2 S3) with a picocli-style or Spring `ApplicationRunner` CLI exposing `generate`, `verify`, `reset` and `--help`; verify `mvn -pl backend/datagen package` builds an executable jar and `java -jar ... --help` lists the commands and options from design D1.
- [ ] 1.2 Implement the safeguard chain (design D7: production env/host denylist, `--confirm-target` match, non-synthetic user check, non-empty refusal for `generate`) running before any write; verify with Testcontainers tests that each refusal exits non-zero and leaves the database and a MinIO bucket unchanged.

## 2. Deterministic core

- [ ] 2.1 Implement the seeded stream factory (`hash(seed, streamName)` children) and the deterministic TSID factory driven by synthetic timestamps; verify unit tests show identical sequences for the same seed, different ones for a different seed, and IDs sorting in the same order as their timestamps.
- [ ] 2.2 Implement user generation (`syn_<index>` usernames, `@synthetic.invalid` emails, one Argon2id hash reused, profile fields); verify a unit test that two runs with the same seed yield identical user rows and that the hash validates the synthetic password with the app's password encoder.
- [ ] 2.3 Implement the follow graph (Zipf popularity, log-normal out-degree, pinned 50/500/2000 buckets, celebrity scaling, sampling without replacement); verify unit tests at 10k users: no self/duplicate edges, average follows within 10% of target, celebrity count and pinned buckets present, median followers below the configured bound.
- [ ] 2.4 Implement posts, media (1-10 per post), likes and comments with timestamps inside the window and never before their post; verify unit tests for the timestamp invariants and per-post media bounds.

## 3. Loading and storage

- [ ] 3.1 Implement image-pool upload (skip existing keys) and commit the pool with `LICENSES.md`; verify a Testcontainers MinIO test that two uploads leave exactly pool-size objects.
- [ ] 3.2 Implement COPY streaming per table in the order of design D6 with in-memory counters written in the rows, chunked transactions, per-table timing output and final `ANALYZE`; verify an integration test generating 1,000 users / 10,000 posts into Testcontainers Postgres migrated with the current Flyway scripts succeeds and prints per-table counts.
- [ ] 3.3 Write the manifest JSON (seed, parameters, counts, bucket users, celebrities, anchor, pool keys); verify the integration test reads the manifest and checks each listed bucket user's following count in the database.
- [ ] 3.4 Add the determinism integration test: generate twice with the same seed into two fresh databases and compare table dumps ordered by primary key; verify it passes, and a seed change makes the follows comparison fail.

## 4. Verify and reset

- [ ] 4.1 Implement `verify` (counter vs `count(*)` checks and graph/timestamp invariants, non-zero exit on mismatch); verify an integration test passes on a fresh dataset and fails after corrupting one follower count.
- [ ] 4.2 Implement `reset` (truncate generated tables only after safeguards pass); verify an integration test that reset followed by generate with the same seed equals a fresh-database run.
- [ ] 4.3 Add an integration test that logs in through the api's login endpoint (api started in the test with the generated database) as a manifest user with the synthetic password; verify it returns an access token, and a synthetic post's media URL returns an image from MinIO.

## 5. Performance and docs

- [ ] 5.1 Run the default dataset locally on the owner's machine and on a 4 vCPU / 16 GB SSD machine if available, record per-table times; if over 30 min, implement the `--fast-indexes` fallback from D6 and re-measure; verify the measured total is written into `docs/benchmarks/dataset.md`.
- [ ] 5.2 Write `docs/benchmarks/dataset.md`: purpose, parameters and defaults, distributions, safeguards, the exact commands for local compose and the load environment, and expected row counts; verify by following the doc from a clean `docker compose up` to a successful `verify` at the small size.

## 6. Integration check

- [ ] 6.1 From a clean checkout run `docker compose up`, apply migrations, run `generate` at 1,000 users, `verify`, then log into the web app as a manifest user; verify the home feed and a profile grid show synthetic posts with images and CI is green.

## Workflow follow-up

- Archive the change after review (`openspec archive add-synthetic-data-generator`).
