# User search latency

Username prefix search (`GET /api/v1/search/users`) must answer within 100 ms at the 95th
percentile on 100,000 users (`openspec/specs/user-search/spec.md`, "Search latency").

## Result

| Dataset | Queries | p50 | p95 | max |
|---|---|---|---|---|
| 100,000 users, power-law follower counts | 500 (half 2-character, half 3-character prefixes) | 4.56 ms | 8.80 ms | 14.03 ms |

Measured server-side (the `UserSearchService` call, without HTTP), on 2026-12-14.

- **Machine:** Intel Core i5-1135G7 (4 cores, 8 threads), 16 GB RAM, Windows 11; Docker Desktop
  with 8 CPUs and 7.7 GB for containers.
- **Database:** Postgres 18 in Testcontainers (the CI image), default settings, warm cache.

## Query and plan

```sql
SELECT id, username, display_name, avatar_media_id, follower_count
FROM users
WHERE username >= :q AND username < :q || '~'
ORDER BY (username = :q) DESC, follower_count DESC, username ASC
LIMIT :limit
```

`username` is `varchar(30) COLLATE "C"`, lowercase, `[a-z0-9._]` only. In byte order every such
username sorts below `~`, so `[q, q || '~')` holds exactly the usernames starting with `q`, and
`_` needs no escaping. The existing unique index serves it:

```text
Limit  (cost=1869.58..1869.60 rows=10 width=151)
  ->  Sort  (cost=1869.58..1884.58 rows=6000 width=151)
        Sort Key: (((username)::text = 'an'::text)) DESC, follower_count DESC, username COLLATE "C"
        ->  Bitmap Heap Scan on users
              ->  Bitmap Index Scan on uq_users_username  (cost=0.00..204.42 rows=6000 width=0)
                    Index Cond: (((username)::text >= 'an'::text) AND ((username)::text < 'an~'::text))
```

Ranking by followers means reading every match of the prefix before the top-N sort. On this
dataset the broadest 2-character prefix matches about 6,000 users (one sixteenth of the table),
which still sorts in a few milliseconds. If a much larger dataset makes broad prefixes too slow,
the design's fallbacks are to rank only the first 2,000 matches in username order or to require 3
characters; neither is needed at this size.

## Dataset

Generated inside a transaction that is rolled back afterwards, so the shared test database is
unchanged:

- usernames from three of 16 syllables (`an`, `ma`, `ri`, `jo`, ...) plus `_<n>`, so 2-character
  prefixes hit buckets of about 6,000 users;
- follower counts `floor(1 / (1 - random())^(1/1.16)) - 1` (Pareto, alpha 1.16): most users have
  0 to 2, a few have hundreds of thousands.

## Reproduce

```sh
cd backend
./mvnw -pl api -am verify -Dit.test=UserSearchIT#staysFastOnAHundredThousandUsers \
  -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false
```

The test prints `user-search benchmark: ... p50=..., p95=...` and the plan, and fails if p95 is
100 ms or more or the plan does not use `uq_users_username`.

## Re-check on the synthetic dataset

On the default synthetic dataset (`docs/benchmarks/dataset.md`: 100,000 users with `first.last<n>`
usernames, the largest 2-character prefix holding about 3,400 users), the median of four requests
per prefix through the running api (HTTP, token check and JSON included) was 16-44 ms for
2-character prefixes (`an`, `be`, `ch`, `di`, `em`, `ng`, `no`, `ph`, `tr`) and about 23 ms for
3-character ones.

The generator's first version named every user `syn_<n>`, so `sy` matched all 100,000 users and
took about 130 ms end to end: the broad-prefix case of the design (D4). Real usernames do not
share one prefix, so the generator now produces realistic ones; the D4 fallbacks (rank only the
first 2,000 matches, or require 3 characters) remain available if real data ever looks like that.
