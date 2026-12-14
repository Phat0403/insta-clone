# Design

## Context

See proposal.md for motivation and specs/user-auth/spec.md for behavior. Constraints from the agreed plan: Spring Boot 4 / Java 25 modular monolith (`api` + `worker`), Spring Security, Postgres + Flyway (`ddl-auto=validate`), Valkey (everything in it rebuildable or safe to lose), TSID-style 64-bit ids serialized as strings, REST under `/api/v1`, RFC 9457 problem+json, React + Vite + TanStack Query SPA on Cloudflare Pages at `app.<domain>`, API at `api.<domain>` behind Caddy on one VM. `bootstrap-project-skeleton` supplies modules, compose (Postgres, Valkey, MinIO), problem+json handler and health endpoints.

## Goals / Non-Goals

**Goals:**
- A stateless access-token check on every request (no DB hit) so later hot paths (feed) stay cheap.
- Refresh tokens that are revocable, rotation-based and theft-detecting, with nothing secret stored in the clear.
- One API contract that serves web now and React Native later.

**Non-Goals:**
- Email verification, password reset, OAuth/Google login, MFA, "log out all devices", account deletion, username change (Tier 4 or never).
- Access-token revocation before expiry (accepted 15-minute window).
- Admin roles; every account has the same authority.

## Decisions

### D1. Endpoints
`POST /api/v1/auth/signup`, `POST /api/v1/auth/login`, `POST /api/v1/auth/refresh`, `POST /api/v1/auth/logout`, `GET /api/v1/me`. Login/signup/refresh respond `{ accessToken, expiresIn, user: { id, username } }` (+ `refreshToken` for mobile). `/api/v1/auth/**` and `/actuator/health/**` are `permitAll`; everything else `authenticated()`.
*Alternative:* sessions with server-side state (Spring Session). Rejected: the plan fixes JWT + refresh; stateless access check also suits the feed path.

### D2. Access token = HS256 JWT via Spring Security resource server
Claims: `sub` = user id (string), `iss`, `iat`, `exp` (+15 min). Signed with a 256-bit secret from env `AUTH_JWT_SECRET`; startup fails if missing or too short. Validation through `spring-boot-starter-oauth2-resource-server` with a `NimbusJwtDecoder` on the secret key, which also gives standard 401 handling (customized to emit problem+json). Username is NOT put in the token (keeps it minimal; usernames are immutable anyway, so it could be added later).
*Alternative:* RS256 key pair. Rejected for now: issuer and verifier are the same process; a single secret is simpler to rotate in Terraform/CI. Switching later only changes the decoder.

### D3. Refresh token storage, rotation and reuse detection
Token = 32 random bytes from `SecureRandom`, base64url (43 chars). DB stores `SHA-256(token)` (a fast hash is correct here: the input has 256 bits of entropy, unlike passwords).
Table `refresh_tokens(id bigint pk, user_id bigint fk, family_id bigint, token_hash bytea unique, created_at, expires_at, used_at null, revoked_at null)`, indexes on `token_hash` (unique) and `family_id`.
Refresh transaction: `SELECT ... WHERE token_hash = ? FOR UPDATE` -> not found / revoked / expired -> 401; `used_at` set -> revoke family (`UPDATE ... SET revoked_at = now() WHERE family_id = ? AND revoked_at IS NULL`), log `auth.refresh_reuse` WARN with user id + family id, 401; else set `used_at`, insert new row (same family, new 30-day expiry), issue JWT. The revoke on reuse must commit even though the response is 401: the service returns a result enum rather than throwing inside the transaction.
`FOR UPDATE` makes two concurrent requests with the same token serialize: the second sees `used_at` and is treated as reuse — which is why D7 serializes refreshes client-side.
*Alternative:* grace window where a just-rotated token is still accepted for N seconds. Rejected: it requires returning the already-issued successor token (would need storing it in clear) or issuing a parallel token (weakens detection).
*Alternative:* store refresh tokens in Valkey. Rejected: Valkey must be safe to lose; losing it would log everyone out.

### D4. Web cookie vs mobile body
A request header `X-Client-Platform: mobile` selects mobile mode (token in body; refresh/logout read `{ refreshToken }` from body). Any other value or absence = web mode: cookie `refresh_token`, `HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth; Max-Age=2592000`, `Domain` unset (host-only on `api.<domain>`). `app.<domain>` and `api.<domain>` are the same site, so SameSite=Strict cookies are sent on the SPA's `fetch(..., { credentials: 'include' })`. CORS on the api allows exactly the configured web origin with credentials. As CSRF defense in depth, refresh and logout in web mode require header `X-Requested-With: fetch` (forces a CORS preflight that a foreign origin cannot pass).
Local dev (implementation): no Vite proxy. The web app on `localhost:5173` calls the API on `localhost:8080` directly with CORS + credentials, which is the same cross-origin, same-site shape as `app.`/`api.<domain>` in production, so cookie and CORS bugs show up locally; browsers treat `localhost` as a secure context, so the `Secure` cookie works over HTTP (verified in Chromium by the Playwright suite). Logout in web mode also requires `X-Requested-With: fetch` (403 otherwise) so another site cannot log a user out.

### D5. Passwords: Argon2id
Spring Security `Argon2PasswordEncoder` (BouncyCastle) with OWASP minimum parameters m=19 MiB, t=2, p=1, 16-byte salt, 32-byte hash, encoded as a PHC string. Login for an unknown identifier still runs one `matches` against a fixed dummy hash so timing does not reveal account existence. At ~19 MiB per hash, the 4 GB VM can sustain the login rate limits comfortably; parameters live in config so they can be raised and `upgradeEncoding` re-hashes on next login.
Common-password list: the top 10,000 entries of a public breached-password list bundled as a resource, loaded into a `HashSet` at startup.

### D6. Rate limiting in Valkey
Fixed-window counters: `INCR rl:{rule}:{key}:{window}` + `EXPIRE` in a Lua script (atomic). Rules: `login-ip` 10/60 s, `login-id-fail` 5/900 s (incremented only on failure, checked before verifying credentials), `signup-ip` 5/3600 s. All thresholds in `application.yml` under `app.rate-limit.*`; the E2E/test profile raises them. Client IP: Caddy is the only trusted proxy; the API reads the first hop that Caddy sets. (Implementation) `server.forward-headers-strategy=native`: Tomcat's `RemoteIpValve` honours `X-Forwarded-For` only from private-network addresses (Caddy on the Docker network), and the API port is never published publicly; if Cloudflare proxying is enabled on `api.<domain>`, Caddy maps `CF-Connecting-IP`. The test and E2E environments raise the limits (`e2e` Spring profile, activated by the compose `app` profile) and `RateLimitIT` checks the real ones.
If Valkey is unavailable the limiter **fails open** (request allowed, WARN log, `auth_rate_limiter_errors_total` metric): Valkey is defined as safe to lose, and Argon2 cost already bounds brute-force speed.
*Alternative:* Bucket4j / token bucket. Rejected: a 20-line Lua fixed window is enough and easy to explain; sliding precision is not needed.

### D7. Web session handling
Access token kept in a module-level variable (never localStorage). On app start the SPA calls `/auth/refresh`; success -> signed in, 401 -> signed out. The API client attaches the bearer token, and on 401 performs one refresh then retries once. Refresh is single-flight inside a tab (shared promise) and across tabs via the Web Locks API (`navigator.locks.request('auth-refresh', ...)`): because the cookie jar is shared, a tab that waited on the lock sends the already-rotated cookie, avoiding false reuse detection. A proactive refresh is scheduled ~60 s before `expiresIn` elapses.
Routes: `/signup`, `/login` (public); everything else wrapped in a `RequireAuth` layout that redirects to `/login?next=<path>`. The authenticated shell has a top nav (Home, own profile link, Log out); Home is a placeholder until `add-naive-home-feed`.

### D8. Validation and errors
Username/email/password rules implemented once in `common` validators and reused by signup. Field errors use problem+json `type` `/problems/validation` with an `errors: [{ field, message }]` extension; conflicts use `/problems/username-taken` and `/problems/email-taken` (409); `/problems/invalid-credentials` (401); `/problems/rate-limited` (429). `username` column is `varchar(30) COLLATE "C"` storing lowercase only, `email` `varchar(254)` lowercase, both with unique constraints, so uniqueness races end in a constraint violation mapped to 409.

### D9. Expired token cleanup
The worker runs a daily `@Scheduled` job deleting `refresh_tokens` rows whose `expires_at` (or `revoked_at`) is older than 7 days, in batches of 1,000. (Implementation) The worker never migrates, so its integration tests apply the api module's Flyway migrations from `../api/src/main/resources/db/migration` (Flyway is a test-only dependency of the worker).

### D10. Implementation notes
- Ids: TSID via `tsid-creator` in `common` (`IdGenerator`).
- Common passwords: the 10,000 most common passwords of 8-128 characters from SecLists' xato 100k list, lowercased (MIT, notice in `backend/THIRD_PARTY_NOTICES.md`); filtering by length keeps the list useful because shorter ones are already rejected.
- The web status page moved from `/` to `/status`; `/` is the authenticated home placeholder and `/:username` a profile placeholder until `add-user-profile`.
- `GET /api/v1/does-not-exist` now needs a token to reach the 404 problem (unauthenticated requests get 401 first); `ApiConventionsIT` covers both.
- The OpenAPI document declares a global `bearerAuth` scheme; public operations clear it with an empty `@SecurityRequirements`, and every error response is documented as `application/problem+json` (`Problem` schema).

## Risks / Trade-offs

- [Stolen access token valid up to 15 min after logout] -> Short lifetime; documented as accepted trade-off.
- [Multi-tab refresh race causing spurious logout] -> Web Locks + single-flight (D7); integration test with two sequential refreshes and a web unit test for the lock.
- [Fail-open limiter lets brute force through while Valkey is down] -> Argon2id cost, metric + log alert; Valkey restarts with the stack.
- [Argon2 memory under login bursts on a 4 GB VM] -> Rate limits; virtual threads do not raise memory per hash; parameters configurable.
- [Username/email enumeration through sign-up 409s] -> Accepted (no email verification in scope); sign-up rate limit slows scraping; login stays non-enumerating.
- [JWT secret leak] -> Secret only in env/Secret Manager via deployment, never committed; rotation = deploy with new secret (users simply refresh).

## Migration Plan

Additive Flyway migrations (`users`, `refresh_tokens`); no existing data. Rollback = previous image; new tables are harmless to older code (expand-only). The JWT secret must be present in every environment before deploying this change.
