# Authentication

Accounts sign up with an email, a username and a password, and log in with either the username
or the email, or continue with a Google account. The behaviour contract is
`openspec/specs/user-auth/spec.md`; this page explains how it is built.

## Tokens

| Token | Format | Lifetime | Where the client keeps it | Where the server keeps it |
|---|---|---|---|---|
| Access token | HS256 JWT, `sub` = account id, `iss` = `insta-clone` | 15 min | Web: JavaScript memory only. Mobile: secure storage | Nowhere (stateless check) |
| Refresh token | 32 random bytes, base64url (43 chars) | 30 days | Web: `refresh_token` cookie. Mobile: secure storage | `refresh_tokens.token_hash` = SHA-256 of it |

Every API call except sign-up, login, Google sign-in, refresh, logout, health and `/v3/api-docs` needs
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
  the same time and return the same 401. Accounts created through Google have no password
  (`password_hash` is null); they take the same path and always get that 401.

## Sign in with Google

```mermaid
sequenceDiagram
    participant B as Browser
    participant G as Google
    participant A as API
    B->>G: GIS button → account chooser popup
    G-->>B: ID token (credential, RS256 JWT)
    B->>A: POST /auth/google { credential }
    A->>G: JWK set (cached, refetched on unknown key id)
    A-->>B: AuthResponse + refresh cookie (as login)
```

- **Web**: `web/src/auth/googleIdentity.ts` adds `https://accounts.google.com/gsi/client` only when
  `VITE_GOOGLE_CLIENT_ID` is set and a login or sign-up page is open, then renders Google's own
  button (`continue_with` / `signup_with`, `outline` or `filled_black` by appearance, popup mode).
  The callback posts the credential and navigates like login. Without a client ID the pages show an
  inert "Continue with Google" button. No CSP is set anywhere today; one added later must allow
  `https://accounts.google.com/gsi/` in `script-src`, `frame-src`, `connect-src` and `style-src`.
- **Verification** (`GoogleIdTokenVerifier`, Nimbus, not a `JwtDecoder` bean so the resource server
  keeps only our own decoder): RS256 signature against `app.auth.google.jwk-set-uri`, `iss` in
  `app.auth.google.issuers`, `aud` contains the client ID, `exp` with 60 s skew on the application
  clock, `email_verified` true and an `email`. Failure: 401 `/problems/invalid-google-credential`.
  Key set unreachable: 503 `/problems/google-unavailable`. No client ID: 404
  `/problems/google-login-disabled`. Each request counts toward the `login-ip` limit first.
- **Accounts** (`GoogleAccounts`): `user_identities (provider, subject)` → account; otherwise the
  account with the same email is linked; otherwise a new account is created with no password, the
  display name from the `name` claim (cut to 50 characters) and a username from the email's local
  part (`Ana.Dev+pics@gmail.com` → `ana.dev`, then `ana.dev1` … `ana.dev99` if taken, `user_` prefix
  below 3 characters; see `DerivedUsernames`). Each attempt is one transaction; a unique violation
  from a concurrent first sign-in retries it (3 attempts). The Google profile photo is not imported.
- **Known trade-off**: password sign-ups do not verify emails, so whoever registers an address
  with a password first owns the account that a later Google sign-in with that address is linked
  to. Email verification would close this.

## Rate limits

Fixed-window counters in Valkey (`rl:<rule>:<key>:<window>`, incremented and expired atomically
by a Lua script):

| Rule | Key | Limit | Counted |
|---|---|---|---|
| `login-ip` | client IP | 10 / minute | every login and Google sign-in attempt |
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
| `app.auth.google.client-id` | `AUTH_GOOGLE_CLIENT_ID` | empty: Google sign-in off (404). Web: `VITE_GOOGLE_CLIENT_ID`, same value |
| `app.auth.google.jwk-set-uri` | | `https://www.googleapis.com/oauth2/v3/certs` |
| `app.auth.google.issuers` | | `https://accounts.google.com`, `accounts.google.com` |
| `app.auth.google.clock-skew` | | `60s` |

Generate a secret with `openssl rand -base64 48`. Rotating it signs every user out of their
current access token only: the web app refreshes and continues. Deployed environments must not run
with the `local` profile, or they would use the development secret.
