# Design

## Context

See proposal.md - Why. By this change the schema exists (Flyway migrations in `backend/api/src/main/resources/db/migration`) for users, refresh tokens, follows, media, posts, likes and comments, all with app-generated 64-bit TSID primary keys and counters stored on rows. The generator is a separate deployable-less CLI module (`backend/datagen`) in the Maven multi-module build. It writes to a local Postgres (docker compose) or to the temporary load-test environment (change 16); never to the live demo.

## Goals / Non-Goals

**Goals:**
- Byte-for-byte reproducible dataset from `(seed, parameters, schema version)`.
- Shape that stresses the feed: heavy-tailed followers, celebrities, guaranteed users at ~50/500/2000 follows.
- Load the default dataset in <= 30 min on a 4 vCPU machine.
- Impossible to run by accident against production or real data.

**Non-Goals:**
- Valkey timelines, job rows or media variants (later changes rebuild/derive them from Postgres).
- Realistic text content (captions/comments are short template sentences).
- Incremental "append more data" mode; the unit of work is a whole dataset.

## Decisions

### D1. CLI shape
Spring Boot non-web application (`spring.main.web-application-type=none`) packaged as an executable jar, reusing `common` (ID generator, password hasher config). Commands: `generate`, `verify`, `reset`. Key options: `--seed` (required), `--users` (100000), `--posts` (1000000), `--avg-follows` (200), `--celebrities` (5), `--window-days` (90), `--anchor` (default `2026-12-01T00:00:00Z`, fixed so the default run is reproducible), `--password` (synthetic password, required), `--confirm-target <host>/<db>`, `--manifest <path>`.
- Alternative: SQL scripts with `generate_series`. Rejected: hard to model power laws and pinned buckets, and not testable in Java.
- Alternative: go through the REST API. Rejected: 1M posts plus 20M follows over HTTP would take many hours and pollute rate limits.

### D2. Determinism
- One `SplittableRandom` root seeded with `--seed`; each table/stream gets its own child seeded with `hash(seed, streamName)` so changing comment generation does not shift follow edges.
- IDs: a deterministic TSID factory (timestamp part = the synthetic `created_at`, node/counter part from a dedicated stream), never the app's runtime generator. TSIDs therefore stay time-sortable and consistent with `created_at`, which the feed cursor relies on.
- Timestamps derived from `--anchor` minus offsets; no `now()`.
- Iteration order is always by ascending index, never over hash sets.

### D3. Follow graph model
- Followers (in-degree) follow a Zipf-like distribution: each user gets a popularity weight `w_i ~ 1/rank^s` (s ~ 1.0 tuned in tests); the top `--celebrities` ranks are scaled so their follower count lands in 10k-50k at the default size.
- Following (out-degree) per user from a log-normal with mean `--avg-follows`, clamped to [0, 5000]; 100+ users per bucket are pinned to exactly 50, 500 and 2000.
- Followees for each user are drawn by weighted sampling without replacement (alias table), excluding self; duplicates rejected. This yields the power-law in-degree and the requested out-degree together.
- Alternative: Barabasi-Albert preferential attachment. Rejected: harder to pin exact out-degree buckets and celebrity ranges.

### D4. Posts, media, activity
- Posts per user proportional to a heavy-tailed activity weight (celebrities and some regular users post more), total ~`--posts`. 1-10 media per post (weighted toward 1-2, mean ~2 per the capacity model).
- Likes: ~5 per post on average, skewed by author popularity (celebrity posts get more); comments ~1 per post on average. Default totals ~5M likes and ~1M comments, chosen to keep load time inside the budget while giving realistic counts.
- Captions/comments from a small template list with deterministic picks.
- All users share one password hash: the generator hashes `--password` once with the app's Argon2id settings and reuses the encoded hash (hashing 100k times would take ~hours). Emails use the reserved domain `@synthetic.invalid`; usernames `syn_<index>` padded.

### D5. Image pool
- ~30 real photos (owner's own or CC0), pre-resized to <= 1440 px long edge, committed in `backend/datagen/image-pool/` with `LICENSES.md`, total < 10 MB.
- Uploaded to object storage under `synthetic/pool/<sha256>.<ext>`; upload skipped if the key exists (idempotent, also makes the "uploaded once" scenario hold).
- Media rows reference pool keys with the "uploaded" state defined by `add-media-upload`, with width/height read from the file. Later, the media-processing backfill (change 18) will process these; content-addressed outputs make the repeated pool images cheap.

### D6. Bulk loading
- PgJDBC `CopyManager` streaming `COPY ... FROM STDIN (FORMAT csv)` per table, rows produced in primary-key order, in this order: users, follows, media, posts/post_media, likes, comments. Counters are computed in memory during generation and written in the same COPY rows (no UPDATE pass).
- Large tables are split into chunks (e.g. 1M rows) each in its own transaction for progress reporting; after load run `ANALYZE`.
- Indexes and FKs stay in place (Flyway owns the schema). If the 30-min budget is missed, the documented fallback is a `--fast-indexes` option that drops non-PK indexes captured from `pg_indexes` and recreates them after load.
- Alternative: JPA batch inserts. Rejected: an order of magnitude slower for 20M+ rows.

### D7. Safeguards (checked before any write, in this order)
1. Refuse if `APP_ENV=production` or the JDBC host matches the configured production host list (`datagen.forbidden-hosts`, prefilled with the Cloud SQL instance connection name).
2. Refuse unless `--confirm-target` equals `<host>/<database>` of the actual connection.
3. Refuse if any user row has an email outside `@synthetic.invalid`.
4. `generate` refuses if synthetic rows already exist (use `reset` first). `reset` deletes only synthetic rows (all rows, since 3 guarantees only synthetic users exist) with `TRUNCATE ... CASCADE` on the generated tables.
- Object storage writes happen only after all checks pass.

### D8. Verify mode
SQL aggregates compare each stored counter against `count(*)` of the underlying rows and check graph invariants (no self-follow, likes/comments after post, timestamps <= anchor). Prints mismatches (first 20 per check) and exits non-zero on any.

### D9. Implementation notes
- **Shared pool objects needed schema and API changes.** `media.object_key` was unique and public URLs were built from the media id. Now URLs are built from `object_key` everywhere (posts, grid, avatars via a Hibernate `@Formula`, search, `/me`), pool images live under `originals/pool/` (already public), V9 keeps uniqueness only outside the pool (partial unique index), and media cleanup never deletes a pool object (only its row). `MediaKeys` moved to `common`.
- Pool keys are `originals/pool/<first 128 bits of SHA-256>.jpg` (the full hash does not fit `varchar(64)`). The 30 photos are CC0 from StockSnap via Openverse, downscaled to at most 1080 px, metadata stripped (`backend/datagen/image-pool/LICENSES.md`).
- **Usernames are realistic** (`first.last<index>`, e.g. `nora.ivanova1497`) instead of `syn_<index>`: with one shared prefix every 2-character search matched all 100,000 users (about 130 ms end to end), which made the search re-check meaningless. Synthetic users are recognised by the `@synthetic.invalid` email domain, which is what safeguard 3 checks.
- The Argon2id hash uses a seeded salt and is encoded in the PHC format Spring Security reads, so it stays reproducible; a unit test verifies it with the api's encoder settings.
- Migrations are packaged under `datagen/migration` and the config is `datagen.yaml`, and the CLI is wired with `@Import` instead of component scanning: the api's integration test (`SyntheticDataLoginIT`) uses this module and must not see migrations twice, a second `application.yaml`, or the CLI runner.
- If the users table exists, the real-user check runs before migrating, so migrations are never applied to a database holding real users.
- Likers, media and follow timestamps are drawn while writing (from their own streams, in row order); everything else is built in memory first so counters go into the COPY rows.
- Small datasets only pin follow-count buckets that fit (`bucket <= (users - 1) / 2`), with up to 110 users per bucket.

## Risks / Trade-offs

- [Load misses 30 min with indexes in place] -> measure early on the small/medium sizes; `--fast-indexes` fallback (D6).
- [Memory: 20M follow edges in memory] -> generate follows per follower in index order and stream to COPY; keep only per-user counters (int arrays of 100k) in memory.
- [Shared password hash means one leaked password logs into every synthetic user] -> acceptable: synthetic users exist only in local/load environments that are destroyed after use.
- [Schema drift breaks the generator when tables change later] -> integration test runs the generator against Testcontainers Postgres migrated with the current Flyway scripts on every build.
- [Synthetic email domain check is bypassable by a real user typing `@synthetic.invalid`] -> it is the third of three independent checks; production host check and explicit confirmation come first.
- [Image licensing] -> only owner photos or CC0 images, listed in `LICENSES.md`.

## Migration Plan

No production migration. The module is additive; removing it removes nothing from api/worker.
