# Proposal

## Why

Every Tier 1 feature (profiles, follows, posts, likes, comments, feed, search) acts on behalf of a user, so the product needs accounts and a secure session model before anything else in Milestone M1 can be built. Building auth first also establishes the security conventions (token handling, password hashing, rate limiting, error format) that later changes reuse.

## What Changes

- New account sign-up with email, username and password, including documented username rules and password policy.
- Login with username or email plus password; logout.
- Short-lived access tokens (JWT, 15 minutes) sent as `Authorization: Bearer` on every protected API call.
- Long-lived opaque refresh tokens, stored only as hashes in Postgres, rotated on every use, with reuse detection that revokes the whole session family.
- Web clients receive the refresh token in an httpOnly Secure SameSite=Strict cookie scoped to the auth path; native mobile clients (later) receive it in the response body.
- Passwords hashed with Argon2id.
- Valkey-backed rate limits on login and sign-up.
- `GET /api/v1/me` returning the authenticated account.
- All non-auth, non-health API endpoints require authentication from now on.
- Web: sign-up and login pages, in-memory access token with silent session restore on reload, protected routes, logout, minimal authenticated app shell (top navigation and a placeholder home page).
- Scheduled cleanup of expired refresh tokens in the worker.
- Tests: unit, Testcontainers integration (Postgres + Valkey), web unit tests, and one Playwright E2E for sign up -> reload -> logout -> login.

## Capabilities

### New Capabilities
- `user-auth`: account registration, credential rules, login/logout, access and refresh token lifecycle (rotation, reuse detection, expiry), authentication of API requests, auth rate limits, and the web session experience.

### Modified Capabilities
_None._

## Impact

- Depends on `bootstrap-project-skeleton` (Maven modules `common`/`api`/`worker`, web SPA, local compose with Postgres and Valkey, problem+json error handling, health endpoints).
- Backend: new `users` and `refresh_tokens` tables (Flyway), Spring Security configuration, new endpoints under `/api/v1/auth/*` and `/api/v1/me`, rate limiter on Valkey, worker cleanup job.
- New dependencies: a JWT library (via Spring Security OAuth2 resource server / Nimbus), BouncyCastle for Argon2id.
- Configuration/secrets: JWT signing secret (env var, injected by deployment), cookie domain, rate-limit thresholds, CORS allowed origin for the web app.
- Web: routing, API client with auth handling, new pages.
- Unblocks: `add-user-profile`, `add-media-upload`, and transitively every M1 feature change.
