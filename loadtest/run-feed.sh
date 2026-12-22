#!/usr/bin/env bash
# Compares the two feed strategies on the synthetic dataset (setup: loadtest/README.md).
# Order naive, timeline, timeline, naive: a slow drift of the machine hits both equally.
# Results: loadtest/results/feed-<pass>-<strategy>-<follows>.json
set -euo pipefail
cd "$(dirname "$0")/.."
export MSYS_NO_PATHCONV=1

bench() { docker compose -f loadtest/compose.bench.yaml "$@"; }

# Ids of one reader's first page: both strategies must return the same posts.
first_page() { # <follows>
  local user token
  user=$(jq -r --arg b "$1" '.buckets[$b][0].username' .datagen/manifest.json)
  token=$(bench exec -T api-a wget -qO- --header 'Content-Type: application/json' \
    --post-data "{\"identifier\":\"$user\",\"password\":\"synthetic-password\"}" \
    http://localhost:8080/api/v1/auth/login | jq -r .accessToken)
  bench exec -T api-a wget -qO- --header "Authorization: Bearer $token" \
    http://localhost:8080/api/v1/feed | jq -c '[.items[].id]'
}

pass=0
for strategy in naive timeline timeline naive; do
  pass=$((pass + 1))
  FEED_STRATEGY=$strategy bench up -d --wait --force-recreate api-a >/dev/null 2>&1
  for follows in 50 500 2000; do
    first_page "$follows" >"loadtest/results/page-$pass-$strategy-$follows.json"
    bench run --rm -T -e BUCKET="$follows" -e STRATEGY="$strategy" -e RATES="${RATES:-25,50,100,200,400}" \
      -e STEP="${STEP:-20}" -e OUT="feed-$pass-$strategy-$follows" k6 run --quiet /scripts/feed.js 2>/dev/null |
      grep -E "^$strategy" | sed "s/^/pass$pass\t/"
  done
done
bench down >/dev/null 2>&1

for follows in 50 500 2000; do
  if [ "$(sort -u loadtest/results/page-*-"$follows".json | wc -l)" -eq 1 ]; then
    echo "same first page in every pass: $follows follows"
  else
    echo "DIFFERENT first pages: $follows follows" >&2
    exit 1
  fi
done
