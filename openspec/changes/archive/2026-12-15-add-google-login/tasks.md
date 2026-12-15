# Tasks

## 1. Data model

- [x] 1.1 Add migration V14: `users.password_hash` nullable, `user_identities` table with primary key `(provider, subject)` and index on `user_id`; verify the API integration tests start (Flyway + Hibernate `validate` pass)

## 2. Username and display-name derivation (common)

- [x] 2.1 Add derived-username functions (base from email local part, numbered candidates, reserved names skipped) and verify `DerivedUsernamesTest` covers dots, plus-addressing, uppercase, accents, too short, too long and numbered suffixes
- [x] 2.2 Add display-name fitting for provider names (normalize, drop control characters, cut to 50 code points) and verify it in `ProfileTextTest`

## 3. API: Google sign-in

- [x] 3.1 Add `app.auth.google.*` properties (client-id from `AUTH_GOOGLE_CLIENT_ID`, jwk-set-uri, issuers, clock-skew) and the ID-token verifier (RS256, issuer, audience, expiry with skew on the app clock, verified email) with problem types for invalid credential, disabled and keys unavailable
- [x] 3.2 Add account resolution (identity → email link → create with derived username and display name, retried on unique violations) and `POST /api/v1/auth/google` with the login-ip rate limit and web/mobile session delivery
- [x] 3.3 Make password login reject accounts without a password with the generic invalid-credentials problem
- [x] 3.4 Add `GoogleLoginIT` (local JWKS: new user, repeat sign-in, email linking, numbered username, mobile, rejected tokens create nothing, passwordless password login fails), `GoogleLoginDisabledIT`, a Google case in `RateLimitIT`; verify they pass with `LoginIT`, `SignupIT`, `RefreshTokenIT`, `AccessTokenIT`
- [x] 3.5 Update the OpenAPI snapshot (`OpenApiSnapshotIT -Dopenapi.update=true`) and regenerate `web/src/api/schema.d.ts` with `npm run gen:api`; verify `OpenApiSnapshotIT` passes without the update flag

## 4. Web: Google button

- [x] 4.1 Add `VITE_GOOGLE_CLIENT_ID` typing, `authApi.loginWithGoogle`, and a lazy GIS loader + `GoogleSignInButton` (official button themed by appearance, inert "Continue with Google" with a "G" mark when unconfigured); replace the Facebook buttons on the login and sign-up pages, showing API errors in the existing alert
- [x] 4.2 Add Vitest coverage: inert button without a client ID (no script requested); with a stubbed `google.accounts.id` the callback posts the credential and navigates to `next`; an API rejection is shown; verify with `npx vitest run` on the auth and routes tests plus `format:check`, `lint`, `typecheck`

## 5. Configuration and docs

- [x] 5.1 Add `AUTH_GOOGLE_CLIENT_ID` to the compose api service, create `web/.env.example` documenting `VITE_GOOGLE_CLIENT_ID`, and document creating the Google client and setting both values in the README "Configuration" section; verify the README steps name the authorized origin `http://localhost:5173`
- [x] 5.2 Add a "Sign in with Google" section to `docs/architecture/auth.md` (flow, verification, account resolution, configuration, the unverified-email linking risk) and update the README's inert-controls list

## 6. Verification

- [x] 6.1 Run `openspec validate add-google-login --strict` and confirm it passes
