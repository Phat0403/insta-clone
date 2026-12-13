# Proposal

## Why

The feed and media work in Milestone M3 must be justified by measurements, and the naive feed baseline (change 16) can only be measured against a realistically shaped dataset. A hand-made dataset of a few users says nothing about a feed at ~100k users with celebrity accounts, so we need a repeatable, deterministic way to fill a non-production database with a realistic social graph before any load test runs.

## What Changes

- New Maven module `backend/datagen`: a command-line generator that writes a synthetic dataset straight into a migrated Postgres schema (the same Flyway schema the api uses).
- Deterministic output: the same seed and parameters always produce the same users, IDs, follow edges, posts, media, likes and comments.
- Default dataset: ~100,000 users, a power-law follow graph (average ~200 follows, a handful of celebrities with 10k-50k followers), ~1,000,000 posts with 1-10 images each, likes and flat comments.
- Images: a small committed pool of real, license-clean images is uploaded once to object storage; every synthetic media row reuses a pool object, so 1M posts do not need 1M files.
- Bulk loading with Postgres `COPY` so the default dataset loads in tens of minutes, not hours.
- Stored counters (followers, following, posts, likes, comments) are written consistent with the generated rows, and a verify mode checks it.
- All synthetic users can log in with one documented password, and a manifest file lists sample users per follow-count bucket (~50 / ~500 / ~2000 follows) and the celebrity accounts for the load tests.
- Safeguards: the generator refuses to run against production or against any database holding non-synthetic data.

## Capabilities

### New Capabilities
- `synthetic-data`: deterministic generation, bulk loading, consistency verification and production safeguards for the synthetic measurement dataset.

### Modified Capabilities
- None.

## Impact

- Code: new module `backend/datagen` (depends on `common`); a small committed image pool under `backend/datagen/image-pool/` with license notes; docs in `docs/benchmarks/dataset.md`.
- Systems: writes to a local or load-test Postgres and object storage (MinIO locally, the load environment's storage later). Never touches the live demo.
- Depends on earlier changes: `add-follow-graph` (follows table and counts), `add-photo-posts` (posts and media rows), `add-post-likes` (likes and like count), `add-post-comments` (comments and comment count). Also relies on `add-user-auth` (users, Argon2id password hash format) and `add-media-upload` (media row states and object key layout) through those.
- Consumed by: `add-feed-load-tests` (dataset and manifest) and later `measure-feed-and-media`.
