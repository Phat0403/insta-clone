# Tasks

## 1. Backend search

- [ ] 1.1 Implement query normalization and validation (strip, leading `@`, lowercase, length 2..30, username alphabet, limit 1..20) in `common`; verify with parameterized unit tests for ` @ANA `, `a`, `an`, `an%`, a 31-character query and limits 0/10/21.
- [ ] 1.2 Implement `GET /api/v1/search/users` with the range-scan prefix query (design D3, username order only); verify with integration tests for prefix matching (`ana_dev`, `anabel` match, `banana` does not), email not searchable, `a_` matching literally, impossible characters returning empty without a query, 400 for `a`, and 401 without a token.
- [ ] 1.3 Add ranking (exact match, follower count desc, username asc) and the limit parameter; verify with integration tests for exact-match-first ordering, alphabetical tie-break, default limit 10 with 30 matches, and 400 for limit 21.
- [ ] 1.4 Add the 100,000-user latency integration test (design D5) asserting an index scan in `EXPLAIN` and p95 < 100 ms; verify it passes locally.
- [ ] 1.5 Record the measured p50/p95, dataset shape and machine details in `docs/benchmarks/user-search.md`; verify the documented command reproduces the numbers.

## 2. Web

- [ ] 2.1 Regenerate API types and add a `useUserSearch(query)` hook (client normalization, >= 2 chars, 250 ms debounce, cancellation, keep previous data); verify with Vitest tests using fake timers that one request is sent after typing stops and none for a single character.
- [ ] 2.2 Build `UserSearchBox` in the top navigation (ARIA combobox, results with username and display name, "No users found", mouse selection navigating to `/{username}`); verify with Testing Library tests for mouse selection, empty state and accessible roles.
- [ ] 2.3 Add keyboard interaction (arrow keys move highlight, Enter opens, Escape and outside click close); verify with Testing Library user-event tests for each key.
- [ ] 2.4 Add the Playwright E2E: users `e2e_ana_<run>` and others created via API; a signed-in user types the prefix in the navigation search, sees the user, selects it with the keyboard and lands on that profile; verify it passes locally and in CI.

## 3. Integration check

- [ ] 3.1 Run the backend test suite, web unit tests and all E2E specs so far (auth, profile, follow, search) on the local compose stack, and check the OpenAPI document lists the search endpoint with its problem responses.

## Workflow follow-up

- Archive the change after review (`openspec archive add-user-search`) and verify `openspec/specs/user-search/spec.md` was created.
- Re-check search latency with the synthetic dataset once `add-synthetic-data-generator` lands.
