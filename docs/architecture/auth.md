# Authentication

Accounts sign up with an email, a username and a password, and log in with either the username
or the email. The behaviour contract is `openspec/specs/user-auth/spec.md`; this page explains how
it is built.

## Tokens

| Token | Format | Lifetime | Where the client keeps it | Where the server keeps it |
|---|---|---|---|---|
| Access token | HS256 JWT, `sub` = account id, `iss` = `insta-clone` | 15 min | Web: JavaScript memory only. Mobile: secure storage | Nowhere (stateless check) |
| Refresh token | 32 random bytes, base64url (43 chars) | 30 days | Web: `refresh_token` cookie. Mobile: secure storage | `refresh_tokens.token_hash` = SHA-256 of it |

Every API call except sign-up, login, refresh, logout, health and `/v3/api-docs` needs
`Authorization: Bearer <access token>`; otherwise it gets a problem+json 401. Checking the token
needs no database query, which keeps hot paths such as the feed cheap. The cost: a stolen access
token stays valid until it expires (at most 15 minutes, also after logout).

### Web cookie

`refresh_token=…; HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth; Max-Age=2592000`, no
`Domain` (host-only on `api.<domain>`).

- `HttpOnly`: page JavaScript (and therefore an XSS bug) cannot read it.
- `SameSite=Strict`: `app.<domain>` and `api.<domain>` are the same site, so the SPA's
  `fetch(…, { credentials: "include" })` sends it; links from other sites do not.
- `Path=/api/v1/auth`: it is sent only to the auth endpoints, not with every API call.
- Web refresh and logout also require `X-Requested-With: fetch` (403 otherwise). A custom header
  forces a CORS preflight, which only the configured web origin passes.

Locally the web app (`localhost:5173`) calls the API (`localhost:8080`) directly; both are
`localhost`, so this is the same cross-origin, same-site setup as production, and browsers treat
`localhost` as secure, so the `Secure` cookie works over plain HTTP.

### Mobile

A client that sends `X-Client-Platform: mobile` gets the refresh token in the response body
(`refreshToken`) and sends it in the body of refresh and logout. No cookie is set.

## Refresh token rotation and reuse detection

```mermaid
sequenceDiagram
    participant C as Client
    participant A as API
    participant DB as Postgres
    C->>A: POST /auth/refresh (R1)
    A->>DB: SELECT … WHERE token_hash = sha256(R1) FOR UPDATE
    A->>DB: mark R1 used, insert R2 (same family)
    A-->>C: new access token + R2
    Note over C,A: An attacker who copied R1 replays it
    C->>A: POST /auth/refresh (R1 again)
    A->>DB: R1 already used: revoke every token of the family
    A-->>C: 401
```

- Every login or sign-up starts a new **family**. Each refresh marks the presented token used
  and issues a successor in the same family.
- Presenting an already used token means two parties hold it. The whole family is revoked (the
  revocation commits even though the response is 401), and a `security` log line
  `auth.refresh_reuse user_id=… family_id=…` is written. Other families (other devices) keep
  working.
- `FOR UPDATE` makes two refreshes with the same token run one after the other; the second one is
  treated as reuse. The web app therefore never sends two refreshes at once (next section).
- Logout revokes the family and clears the cookie; it answers 204 even without a session.
- The worker deletes tokens that expired or were revoked more than 7 days ago, daily at 03:30 UTC
  in batches of 1,000.

## Web session handling

- On start the app calls `/auth/refresh`; success means signed in, 401 means signed out. Reloading
  the page therefore keeps the user signed in without storing anything in `localStorage`.
- Every API call goes through `apiFetch`: it adds the bearer token, and on a 401 refreshes once and
  retries once.
- Refreshes are single-flight within a tab (one shared promise) and serialized across tabs with the
  Web Locks API (`auth-refresh`). The cookie jar is shared between tabs, so a tab that waited for the
  lock sends the cookie the other tab just received instead of replaying a rotated one.
- A timer refreshes 60 seconds before the access token expires.
- Protected pages redirect signed-out visitors to `/login?next=<path>` and return them afterwards
  (only same-app paths are accepted as `next`).

## Passwords

- Rules: 8–128 characters (Unicode code points), not equal to the username or email, not one of the
  10,000 most common passwords of 8+ characters (bundled list from SecLists, MIT). No
  character-class rules.
- Stored as Argon2id PHC strings: 19 MiB memory, 2 iterations, 1 lane, 16-byte salt (OWASP
  minimum). Parameters are in `app.auth.argon2`; raising them re-hashes each password at its next
  login.
- Login with an unknown identifier still verifies against a fixed dummy hash, so both failures take
  the same time and return the same 401.

## Rate limits

Fixed-window counters in Valkey (`rl:<rule>:<key>:<window>`, incremented and expired atomically
by a Lua script):

| Rule | Key | Limit | Counted |
|---|---|---|---|
| `login-ip` | client IP | 10 / minute | every login attempt |
| `login-id-fail` | normalized identifier | 5 / 15 minutes | failed logins; checked before the password |
| `signup-ip` | client IP | 5 / hour | every sign-up attempt |

Over the limit: 429 problem+json with `Retry-After`. Limits are in `app.rate-limit.rules`; the `e2e`
profile raises them. If Valkey is unavailable the limiter **fails open** (request allowed, warning
logged, `auth.rate_limiter.errors` incremented), because Valkey may be lost and Argon2 already
makes guessing slow.

The client IP comes from `X-Forwarded-For`, trusted only when the request arrives from a
private-network address (Tomcat `RemoteIpValve`, `server.forward-headers-strategy=native`). In
production that is Caddy on the Docker network; the API port is never published to the internet.

## Configuration

| Setting | Env var | Default |
|---|---|---|
| `app.auth.jwt-secret` | `AUTH_JWT_SECRET` | none; required, at least 32 bytes. The `local` profile has a development-only value |
| `app.auth.access-token-ttl` | | `15m` |
| `app.auth.refresh-token-ttl` | | `30d` |
| `app.web.allowed-origins` | | `http://localhost:5173` |

Generate a secret with `openssl rand -base64 48`. Rotating it signs every user out of their
current access token only: the web app refreshes and continues. Deployed environments must not run
with the `local` profile, or they would use the development secret.
