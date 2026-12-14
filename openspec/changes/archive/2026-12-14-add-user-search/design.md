# Design

## Context

See proposal.md for motivation and specs/user-search/spec.md for behavior. From earlier changes: `users.username` is `varchar(30) COLLATE "C"`, lowercase only, characters `[a-z0-9._]`, with a unique B-tree index (`add-user-auth`); `users.display_name` and `users.follower_count` exist (`add-user-profile`), the latter maintained by `add-follow-graph`. All endpoints require authentication. Plan: username prefix search only; explore/recommendations never; synthetic dataset ~100k users with a power-law follow graph.

## Goals / Non-Goals

**Goals:**
- Type-ahead speed using the existing unique index, no new infrastructure.
- Deterministic, explainable ranking.

**Non-Goals:**
- Display-name, full-text, fuzzy or typo-tolerant search; search over posts/captions or hashtags.
- Personalized ranking (e.g. people I follow first), recent-search history.
- A dedicated search engine (Elasticsearch/OpenSearch) or trigram index.
- Rate limiting search (not in the plan; the endpoint is cheap and authenticated).
- Avatars in results (only if a later change extends user summaries).

## Decisions

### D1. Endpoint and response
`GET /api/v1/search/users?q=<query>&limit=<1..20, default 10>` -> `{ items: [{ id, username, displayName, followerCount }] }`. A bounded top-N list, deliberately without a cursor: the plan's cursor rule targets unbounded lists, and page 2 of a type-ahead has no use. Errors: 400 `/problems/validation` for normalized length < 2 or bad limit.

### D2. Normalization
`strip()` -> remove one leading `@` -> lowercase (`Locale.ROOT`). Then: length < 2 -> 400; length > 30 or any char outside `[a-z0-9._]` -> 200 with empty items, no query executed. Since the query alphabet is then exactly the username alphabet, no pattern-escaping is needed.

### D3. Range scan on the existing C-collation index
```
SELECT id, username, display_name, follower_count
FROM users
WHERE username >= :q AND username < :q || '~'
ORDER BY (username = :q) DESC, follower_count DESC, username ASC
LIMIT :limit
```
With `COLLATE "C"` (byte order) and an alphabet whose highest byte is `z` (0x7A) < `~` (0x7E), the range `[q, q~)` contains exactly the usernames starting with `q`, and Postgres serves it from the existing unique B-tree. Using a range instead of `LIKE 'q%'` also makes `_` literal by construction (spec "Underscore matched literally").
*Alternative:* `LIKE :q || '%'` with escaping — equivalent plan but needs escape handling for `_`. *Alternative:* `pg_trgm` GIN index — supports infix/fuzzy matching we do not need, larger index, slower writes.

### D4. Ranking cost and its bound
Ordering by `follower_count` requires reading every prefix match before the top-N sort (top-N heapsort, cheap per row). With 2-character minimum and ~100k users, the largest prefix buckets are a few thousand rows (estimated, to be measured); at 1M users the worst bucket may reach tens of thousands. Mitigation if the latency requirement is missed at scale: cap candidates (`WITH c AS (... ORDER BY username LIMIT 2000)`) and document that ranking is then approximate for very broad prefixes, or raise the minimum length to 3. Neither is applied until measurements show a need.

### D5. Latency verification
An integration test (Testcontainers Postgres) bulk-inserts 100,000 users with `generate_series` (usernames from a realistic syllable mix, follower counts from a Pareto-like distribution), `ANALYZE`s, asserts via `EXPLAIN` that the query uses an index scan on the username index, and measures p95 over 500 random 2- and 3-character prefixes. The API's Micrometer HTTP timer for the endpoint provides production latency once `add-observability-baseline` is deployed.

### D6. Web
`UserSearchBox` in the top navigation following the WAI-ARIA combobox pattern (`role="combobox"`, `listbox`, `aria-activedescendant`). Input is normalized client-side with the same rules; requests start only at >= 2 normalized characters, debounced 250 ms, via TanStack Query keyed `['user-search', q]` with `staleTime` 30 s and `placeholderData: keepPreviousData`; TanStack Query's `AbortSignal` cancels superseded requests. Arrow keys move the highlight, Enter navigates to `/{username}`, Escape and outside click close, "No users found" on empty results.

### D7. Implementation notes
- Results include `avatarUrl` (nullable): post and comment authors gained it as `UserSummary`, and the type-ahead shows avatars like Instagram.
- Normalization and limits live in `common` as `UserSearchRules`; a query that cannot match any username (too long, or a character outside `[a-z0-9._]`) returns an empty list without touching the database.
- The latency test seeds 100,000 users inside a rolled-back transaction and measures the service call (p50 4.6 ms, p95 8.8 ms locally, plan uses `uq_users_username`); ranking tests that set follower counts directly also roll back, because other integration tests check counters against the follows table database-wide. Numbers: `docs/benchmarks/user-search.md`.
- Web: the search box replaces the logo on narrow screens (the logo shows from `sm` up), so search is available on mobile too. Outside clicks are detected with `pointerdown`; option rows prevent the default pointer action so the input keeps focus.

## Risks / Trade-offs

- [Broad 2-character prefixes on a large table exceed 100 ms] -> D4 mitigations, decided by D5 measurements and later synthetic-data runs.
- [Popular accounts always dominate broad prefixes] -> Intended (matches user expectations); exact match is pinned first so a known username is always reachable.
- [Username enumeration via search] -> Accepted: all accounts are public by product scope; endpoint requires login.

## Migration Plan

No schema migration expected (existing unique index serves the range scan; D5 proves it). If D5 shows otherwise, an additive `CREATE INDEX CONCURRENTLY` migration is added. Rollback = previous image.
