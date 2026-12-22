# Home feed and direct messages under load

Measured on 2026-12-22 on one laptop, load generator included. The numbers compare designs on the
same machine; they are not the capacity of the deployed app. Scripts: `loadtest/`. Raw results:
`raw/2026-12-22-local/`.

- **Machine:** Intel Core i5-1135G7 (4 cores, 8 threads), 16 GB, Windows 11, Docker Desktop with 8
  CPUs and 7.7 GB. k6 2.4.0 limited to 3 CPUs.
- **App:** each API instance limited to 2 CPUs and 1.2 GB, Java 25, default 10 database connections.
- **Data:** 100,000 users, 19,968,303 follows, 999,934 posts (seed 42) in Postgres 18 with default
  settings, warm caches.

## Home feed: query on read vs. precomputed timelines

`GET /api/v1/feed`, first page of 20 posts, 110 readers per group, 20 s per rate after a 30 s
warm-up. Each strategy ran twice in the order naive, timeline, timeline, naive; cells show both
runs. Both strategies returned the same first page. "Naive" is the tuned `LATERAL` query of
`docs/architecture/feed.md`, not the 4.7 s form that was rejected.

p95 latency in ms:

| Reader follows | Requests/s | Naive | Timeline |
|---|---|---|---|
| 50 | 50 | 12 / 12 | 15 / 14 |
| 50 | 200 | 12 / 10 | 38 / 47 |
| 500 | 50 | 26 / 15 | 16 / 16 |
| 500 | 200 | 169 / 78 | 33 / 22 |
| 2,000 | 50 | 75 / 72 | 17 / 18 |
| 2,000 | 100 | 1,400 / 2,858 (saturated) | 19 / 20 |
| 2,000 | 200 | saturated | 28 / 36 |

Completed requests per second when 400 per second were offered:

| Reader follows | Naive | Timeline |
|---|---|---|
| 50 | 400 / 400 | 373 / 381 |
| 500 | 220 / 261 | 400 / 400 |
| 2,000 | 98 / 99 | 368 / 372 |

- The naive query's work grows with the number of follows; the timeline's barely does. For readers
  following 2,000 people, p95 at 50 requests/s is about 4 times lower and maximum throughput about
  3.8 times higher.
- **For readers following 50 people the naive query is faster.** A timeline read costs several
  Valkey round trips plus hydration, more than 50 short index scans.
- Not measured here: the cost of fan-out on write.

## Direct messages across two API instances

1,000 senders connected to one instance, their 1,000 recipients to the other, so every message goes
POST, Postgres, Valkey pub/sub, socket. Delivery is timed from just before the POST until the frame
reaches the recipient. Three runs, 30 s per rate, 2,000 open sockets throughout.

| Messages/s | Delivery p50 (ms) | Delivery p95 (ms) | Delivery p99 (ms) |
|---|---|---|---|
| 50 | 9 / 9 / 9 | 16 / 14 / 14 | 22 / 18 / 19 |
| 100 | 7 / 7 / 7 | 13 / 14 / 12 | 20 / 25 / 17 |
| 200 | 9 / 8 / 9 | 15 / 16 / 19 | 29 / 40 / 50 |
| 300 | 10 / 11 / 10 | 28 / 42 / 30 | 55 / 87 / 73 |
| 400 | 13 / 13 / 16 | 116 / 63 / 145 | 230 / 130 / 231 |

All 94510 messages sent in the three runs arrived exactly once; no socket dropped.

The first attempt delivered 3 of 201 messages. Users whose sockets opened while the instance was
making its first Valkey subscription were never subscribed (a race in how the listener container
starts). The API now holds one permanent subscription; `RealtimeClusterIT` covers it.
