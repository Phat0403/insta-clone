# Synthetic dataset

`backend/datagen` fills a non-production database with a social graph shaped like a real one, so
feed and media performance can be measured and compared across runs. The behaviour contract is
`openspec/specs/synthetic-data/spec.md`.

- **Deterministic.** The same seed, options and schema version give the same rows, byte for byte
  (ids, usernames, timestamps, edges). Nothing reads the clock: timestamps count back from a fixed
  anchor (`2026-12-01T00:00:00Z` by default).
- **Never production.** Every command refuses unless the target is not production and
  `--confirm-target` equals the JDBC URL's `host/database`, and the database holds no real users.
- **Real images.** Posts reuse a pool of 30 CC0 photos, uploaded once under `originals/pool/`.

## What it generates

| | Default (`--users 100000 --posts 1000000 --avg-follows 200`) | Shape |
|---|---|---|
| Users | 100,000 | `first.last<n>` usernames, `@synthetic.invalid` emails, 70% with a display name, 40% with a bio; all share one password (Argon2id, hashed once) |
| Follows | 19,968,303 (mean 199.7 per user) | Following: log-normal, at most 5,000. Followers: heavy-tailed, median 63; 5 celebrities with 17k-27k followers (target 15%-45% of users); nobody else above 5,146 |
| Bucket users | 110 each with exactly 50, 500 and 2,000 follows | for feed load tests; listed in the manifest |
| Posts | 999,934 | per user from a heavy-tailed activity weight (celebrities post 5x); spread over the 90 days before the anchor |
| Media | 2,271,250 (1 to 10 per post, mean 2.3) | each points at one of the 30 pool images |
| Likes | 5,003,865 (mean 5 per post) | more on posts of popular authors; never before the post |
| Comments | 999,889 (mean 1 per post) | template text; never before the post |

Every counter (`follower_count`, `following_count`, `post_count`, `like_count`, `comment_count`)
is computed in memory and written in the same rows, so it matches its rows from the start.

## Load time

The default dataset, loaded into the local compose Postgres 18 on an Intel Core i5-1135G7
(4 cores, 8 threads, 16 GB, NVMe SSD, Windows 11; Docker Desktop with 8 CPUs and 7.7 GB):

| Table | Rows | With indexes in place | `--fast-indexes` |
|---|---|---|---|
| users | 100,000 | 1.7 s | 2.6 s |
| follows | 19,968,303 | 1,213.9 s | 875.3 s |
| media | 2,271,250 | 73.2 s | 66.9 s |
| posts | 999,934 | 29.6 s | 25.9 s |
| post_media | 2,271,250 | 102.7 s | 102.2 s |
| post_likes | 5,003,865 | 255.5 s | 227.1 s |
| comments | 999,889 | 55.1 s | 51.6 s |
| index rebuild | | | 53.7 s (8 indexes) |
| **Total** (with generation, pool check and `ANALYZE`) | | **29 min 1 s** | **23 min 37 s** |

Building the whole dataset in memory takes about 2.5 s; the rest is Postgres. With indexes in
place, follows dominate: 20 million rows go into the primary key in order, but the two secondary
indexes `(followee_id, created_at desc, follower_id desc)` and
`(follower_id, created_at desc, followee_id desc)` receive them in a different order.
`--fast-indexes` drops the secondary indexes of the generated tables (constraint-backed ones stay),
loads, and rebuilds them with `maintenance_work_mem = 512MB`; the dropped definitions are printed
first so an interrupted run can be repaired by hand. The 30-minute budget is met either way on
this machine; use `--fast-indexes` for the default size.

`verify` on the default dataset passes every check in 28 s.

## Run it locally

With the compose stack up (`docker compose -f deploy/compose.dev.yaml up -d`):

```sh
# 1. An empty database next to the app's (the generator migrates it).
docker compose -f deploy/compose.dev.yaml exec postgres createdb -U insta insta_synthetic

# 2. Build the CLI.
cd backend && ./mvnw -pl datagen -am package -DskipTests && cd ..

# 3. Generate. --users 1000 --posts 10000 --avg-follows 20 for a small dataset (about 10 s).
java -jar backend/datagen/target/datagen-0.1.0-SNAPSHOT-exec.jar generate \
  --seed=42 --password=synthetic-password \
  --confirm-target=localhost/insta_synthetic --fast-indexes \
  --manifest=.datagen/manifest.json

# 4. Check it.
java -jar backend/datagen/target/datagen-0.1.0-SNAPSHOT-exec.jar verify
```

The CLI's defaults point at that database and the compose MinIO; override with
`--spring.datasource.url=jdbc:postgresql://host:port/db`, `--spring.datasource.username=...`,
`--spring.datasource.password=...` and `--app.storage.*` (or the matching environment variables).
`reset --confirm-target=localhost/insta_synthetic` deletes every synthetic row (the pool images
stay); `generate` refuses a database that already has users.

To browse the dataset, run a second api on it and point the web app there:

```sh
java -jar backend/api/target/api.jar --spring.profiles.active=local --server.port=8090 \
  --management.server.port=8091 --spring.datasource.url=jdbc:postgresql://localhost:15432/insta_synthetic
cd web && VITE_API_BASE_URL=http://localhost:8090 npm run dev
```

Log in with any user's email from the manifest (for example a 500-follows bucket user) and the
synthetic password. On this machine a warm feed request takes about 25 ms for a user following 50,
35 ms for 500 and 48 ms for 2,000 (end to end over HTTP).

## Load-test environment

The same CLI targets the temporary load-test database (`provision-cloud-infrastructure`); pass its
JDBC URL and credentials, `--confirm-target=<host>/<database>`, and its bucket via
`--app.storage.*`. Add the live demo's database host to `datagen.forbidden-hosts` so it is refused
outright, and keep `APP_ENV=production` set on anything that is production.

## Safeguards, in order

1. `APP_ENV=production`, or a host listed in `datagen.forbidden-hosts`: refuse before connecting.
2. `--confirm-target` differs from the JDBC URL's `host/database`: refuse before connecting.
3. Any user whose email is not `@synthetic.invalid`: refuse (checked before migrating, if the
   schema exists).
4. `generate` on a database that already has users: refuse; run `reset` first.

Object storage is written only after all checks pass. Integration tests cover each refusal and
check that the database and the bucket are unchanged.
