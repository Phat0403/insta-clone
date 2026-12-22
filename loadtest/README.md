# Local load tests

k6 scenarios for the home feed and direct messages, run on one machine against the synthetic
dataset. Results: [`docs/benchmarks/feed-and-chat.md`](../docs/benchmarks/feed-and-chat.md).
The planned cloud runs on dedicated machines are the OpenSpec change `add-feed-load-tests`.

Setup, from the repository root:

1. `docker compose -f deploy/compose.dev.yaml up -d --wait postgres valkey minio`
2. Generate the default dataset into `insta_synthetic`, with `--password=synthetic-password` and
   `--manifest=.datagen/manifest.json` (about 25 minutes, `docs/benchmarks/dataset.md`).
3. `cd backend && ./mvnw -pl api -am package -DskipTests`
4. Mark high-follower authors as the worker would:
   `UPDATE users SET pull_author = true WHERE follower_count >= 10000;`
5. For chat, write 2,000 usernames as a JSON array to `.datagen/chat-users.json`:
   `SELECT json_agg(username) FROM (SELECT username FROM users WHERE follower_count < 1000 ORDER BY id LIMIT 2000 OFFSET 5000) u;`

Run (Git Bash needs `export MSYS_NO_PATHCONV=1`):

```sh
bash loadtest/run-feed.sh        # both feed strategies, about 35 minutes

docker compose -f loadtest/compose.bench.yaml --profile chat up -d --wait api-a api-b
docker compose -f loadtest/compose.bench.yaml run --rm -T -e PAIRS=1000 \
  -e RATES=50,100,200,300,400 -e OUT=chat-1 k6 run --quiet /scripts/chat.js
docker compose -f loadtest/compose.bench.yaml --profile chat down
```
