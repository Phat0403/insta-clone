# Design

## Context

Authentication today is username/email + password (see `openspec/specs/user-auth/spec.md` and
`docs/architecture/auth.md`): the API issues an HS256 access token and a rotating refresh token
(cookie for web, body for mobile). Spring Security's OAuth2 resource server (Nimbus) is already on
the API classpath and validates our own access tokens through the single `JwtDecoder` bean.
`users.password_hash` is `NOT NULL`. Emails are stored lowercase and are never verified. The web
login and sign-up pages carry inert Facebook buttons. Neither `web/index.html` nor any server
configuration sets a Content-Security-Policy, so loading Google's script needs no CSP change.

## Goals / Non-Goals

**Goals:**
- One-click sign-in/sign-up with a Google account on web, reusing the existing session model.
- Safe when unconfigured: no Google traffic from the browser, a clear 404 from the API.
- Testable offline: token verification exercised end to end against a local key set.

**Non-Goals:**
- Importing the Google profile photo (would need a server-side fetch into object storage).
- Unlinking Google, setting a password on a Google-only account, or account settings for links.
- Server-side OAuth redirect flow (authorization code) or other providers.
- Email verification for password sign-ups.

## Decisions

### Google Identity Services ID token, verified by the API
The browser uses Google Identity Services (GIS) with `ux_mode: "popup"`; its callback hands over
an ID token (`credential`), which the web app posts to `POST /api/v1/auth/google`. The API verifies
the token itself and answers with the normal `AuthResponse` plus refresh cookie.
*Alternative:* the authorization-code redirect flow through Spring Security's OAuth2 client. It
needs a client secret, a server-side redirect endpoint and session state across the redirect, and
it would bypass our token/cookie model. The ID-token flow needs only the public client ID.

### Verification with Nimbus, not a second JwtDecoder bean
A `NimbusJwtDecoder.withJwkSetUri(app.auth.google.jwk-set-uri)` restricted to RS256 is built
inside a dedicated component, not exposed as a `JwtDecoder` bean (the resource server would pick
it up instead of, or alongside, our own decoder). Validators replace the defaults:
`JwtTimestampValidator(clock-skew)` on the application `Clock` with expiry required, an issuer
check against `app.auth.google.issuers` (Google uses both `https://accounts.google.com` and
`accounts.google.com`), `JwtAudienceValidator(client-id)`, `email_verified == true` (boolean or
the string `"true"`), and a non-blank `email`. Nimbus caches the key set and refetches it on an
unknown key id. The key-set HTTP client uses 5 s connect/read timeouts.
Error mapping: `BadJwtException` (malformed, bad signature, failed validator, unknown key) →
401 `/problems/invalid-google-credential`; any other `JwtException` (key set unreachable) → 503
`/problems/google-unavailable`. *Alternative:* Google's `google-api-client` verifier: a new
dependency for what Nimbus already does.

### Disabled = 404
With a blank `app.auth.google.client-id` the verifier is not built and the endpoint answers 404
`/problems/google-login-disabled`: the feature does not exist in that deployment, and 503 would
suggest a transient outage worth retrying. The per-IP login limit is consumed before the
enabled check, like login consumes it before looking at credentials.

### Accounts and identities
New table `user_identities (provider, subject, user_id → users ON DELETE CASCADE, email,
created_at)`, primary key `(provider, subject)`, index on `user_id`. `email` records the address
at link time for support/debugging only; resolution never uses it. Resolution order (spec
"Google account resolution"): identity → user with the same lowercase email (link) → new user.
Each attempt runs in its own transaction; a unique violation (two first sign-ins racing on the
same Google id, the same email, or the same derived username) rolls the attempt back and the
whole resolution is retried, up to 3 attempts, after which the request fails with 500. Retrying
inside one transaction is impossible in Postgres once a statement failed.

`users.password_hash` becomes nullable (V14). Password login treats a null hash as a mismatch but
still runs one Argon2 verification against the dummy hash, so timing matches; the check
`hash != null` is applied after the comparison, so the dummy hash's own plaintext can never log
into a passwordless account.

### Username derivation (common module)
Pure functions next to `CredentialRules`: from the email's local part drop `+tag`, lowercase,
NFKD-decompose and drop combining marks, drop characters outside `[a-z0-9._]`, collapse `..`,
strip leading/trailing periods, cut to 30 (strip a trailing period again). Fewer than 3
characters → `user_` prefix (an empty result becomes `user`). Candidates are the base (unless
reserved) then `base1` … `base99`, each cut so the number fits in 30 characters. One query finds
which candidates are taken; the first free one wins. If all 100 are taken a random 6-digit number
is used. *Alternative:* sequential `exists` queries per suffix: unbounded round trips for common
names.

The display name comes from the `name` claim through the display-name normalization (NFC, trim),
with control characters dropped and cut to 50 code points; empty becomes none.

### Web
`web/src/auth/googleIdentity.ts` loads `https://accounts.google.com/gsi/client` once (a
module-level promise, reset after a failed load) only when `VITE_GOOGLE_CLIENT_ID` is set and
`GoogleSignInButton` mounts on the login or sign-up page; the button then calls
`google.accounts.id.initialize({ client_id, callback, ux_mode: "popup" })` and `renderButton`
into a container with `text` `continue_with` (login) / `signup_with` (sign-up), theme
`filled_black` in dark mode and `outline` in light, `width` 268. The callback calls
`authApi.loginWithGoogle(credential)`, which sets the session like login; the page then
navigates to `next`. Errors go to the page's existing alert area. Without a client ID an
`InertButton` "Continue with Google" with an inline multi-colour "G" is rendered. The login page
must not gain an accessible name containing "Log in" (tests select the submit button by that
substring).

## Risks / Trade-offs

- [Pre-registration takeover: emails of password accounts are not verified, so someone could
  register a victim's email with a password before the victim first uses Google; linking would
  then put the victim into an account the registrant can also enter] → Accepted for this
  portfolio app per the agreed linking rule; the proper fix is email verification for password
  sign-ups (out of scope, noted in the auth doc).
- [Google's key set unreachable] → 503 with a distinct problem type; password login unaffected.
  Nimbus keeps serving cached keys between refreshes.
- [GIS button rendering depends on Google's script and third-party cookies/FedCM in the browser]
  → Errors surface in the page; password login stays available beside it.
- [Username suffix exhaustion for very common names] → random 6-digit fallback plus retry on
  unique violation.

## Migration Plan

V14 is additive (drop `NOT NULL`, new table). Old code lacks the null-hash guard (it would compare
a passwordless account against the dummy hash, whose plaintext is in the source), so roll the code
back only before Google sign-in is enabled or delete passwordless accounts first. Enable by setting
`AUTH_GOOGLE_CLIENT_ID` on the API and `VITE_GOOGLE_CLIENT_ID` at web build time, and adding the
web origin to the Google client's authorized JavaScript origins.
