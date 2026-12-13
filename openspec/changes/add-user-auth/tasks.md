# Tasks

## 1. Schema and dependencies

- [ ] 1.1 Add Spring Security, OAuth2 resource server and BouncyCastle dependencies to `backend/api`; verify `./mvnw -pl api verify` still passes and the app starts locally with a dev `AUTH_JWT_SECRET`.
- [ ] 1.2 Add Flyway migration creating `users` (id, username `varchar(30) COLLATE "C"` unique, email `varchar(254)` unique, password_hash, created_at, updated_at) and `refresh_tokens` (design D3) with indexes; verify the Testcontainers context test boots with `ddl-auto=validate`.

## 2. Credential rules and sign-up

- [ ] 2.1 Implement username, reserved-name, email and password validators in `common` (rules from the spec, bundled common-password list); verify with parameterized JUnit tests covering every spec example (`ab`, `ana-dev`, `.ana`, `ana.`, `an..a`, `settings`, `abc1234`, `password123`, uppercase normalization).
- [ ] 2.2 Configure the Argon2id encoder (m=19 MiB, t=2, p=1) and implement `POST /api/v1/auth/signup` (TSID id, lowercase normalization, unique-violation -> 409 problems); verify with an integration test asserting 201, a stored `$argon2id$` hash, 409 for case-insensitive duplicates and 400 field errors.

## 3. Tokens, login and authentication

- [ ] 3.1 Implement JWT issuing (HS256, 15 min, `sub` = id) and the resource-server decoder with problem+json 401 entry point; secure all endpoints except `/api/v1/auth/**` and health; verify with tests for valid, missing, expired (clock-shifted) and tampered tokens.
- [ ] 3.2 Implement `POST /api/v1/auth/login` (username or email, dummy-hash path for unknown identifiers, identical 401 problem) and `GET /api/v1/me`; verify with integration tests for both identifier types, wrong password, unknown user, and that no response contains the password or hash.
- [ ] 3.3 Implement refresh token issuing, web cookie vs `X-Client-Platform: mobile` body delivery, and `X-Requested-With` check for web refresh/logout; verify with tests asserting exact cookie attributes and the mobile body variant.
- [ ] 3.4 Implement `POST /api/v1/auth/refresh` with rotation, expiry and family revocation on reuse (revocation committed despite the 401) and a WARN security log; verify with integration tests: rotate R1->R2, replay R1 -> 401 and R2 -> 401, a second family still works, 31-day-old token -> 401.
- [ ] 3.5 Implement `POST /api/v1/auth/logout` (revoke family, clear cookie, always 204); verify with an integration test that refresh after logout returns 401.
- [ ] 3.6 Configure CORS for the web origin with credentials; verify a preflight from the configured origin succeeds and one from another origin is rejected.

## 4. Rate limiting

- [ ] 4.1 Implement the Valkey fixed-window limiter (Lua INCR+EXPIRE) with configurable rules, fail-open behavior and an error metric; verify with a Testcontainers Valkey test of window counting and a test that a stopped Valkey lets requests through.
- [ ] 4.2 Apply `login-ip`, `login-id-fail` and `signup-ip` rules with 429 + `Retry-After` problem responses and trusted-proxy client IP resolution; verify with integration tests for the 11th login per IP, the 6th failed login per identifier (even with correct password) and the 6th sign-up per IP.

## 5. Worker cleanup

- [ ] 5.1 Add the daily batched cleanup job for expired/revoked refresh tokens in `worker`; verify with an integration test that rows older than 7 days are deleted and fresh rows kept.

## 6. Web

- [ ] 6.1 Generate API types from the OpenAPI spec and build the auth API client (in-memory access token, bearer header, 401 -> single refresh + retry, single-flight + Web Locks); verify with Vitest tests for retry-once, concurrent calls triggering one refresh, and no token in localStorage.
- [ ] 6.2 Add routing with `RequireAuth` (redirect to `/login?next=`), session bootstrap via refresh on app start, proactive refresh timer, and the authenticated shell (nav with username, Home placeholder, Log out); verify with Testing Library tests for redirect and return-to-next.
- [ ] 6.3 Build sign-up and login pages with field-level error display from problem+json; verify with Testing Library tests for success navigation and a taken-username error.
- [ ] 6.4 Add the Playwright E2E "sign up -> reload stays signed in -> log out -> log in" against the local compose stack (test profile with raised rate limits); verify it passes locally and in CI.

## 7. Documentation

- [ ] 7.1 Document the auth flow (token lifetimes, cookie, reuse detection, rate limits, required `AUTH_JWT_SECRET`) in `docs/architecture/auth.md` and the env var in the deployment README; verify the documented local setup steps start a working sign-up flow.

## 8. Integration check

- [ ] 8.1 Run the full backend test suite, web unit tests and the auth E2E on the local compose stack, then check the generated OpenAPI lists all auth endpoints with problem responses.

## Workflow follow-up

- Archive the change after review (`openspec archive add-user-auth`) and verify `openspec/specs/user-auth/spec.md` was created.
