# Proposal

## Why

Signing up today means choosing a username and a password, and the login and sign-up pages show
an inert "Facebook" button where Instagram offers a one-click provider login. Letting people
continue with their Google account removes the password step for most visitors and turns the
dead button into a working feature. The Google OAuth Web client now exists, so the feature can be
configured locally and in deployed environments.

## What Changes

- New endpoint `POST /api/v1/auth/google` that accepts a Google ID token (the `credential` from
  Google Identity Services), verifies it, and starts the same session as login (access token plus
  refresh cookie for web, refresh token in the body for mobile).
- Sign-in resolves the account by the Google account id first, then by the verified email
  (linking the Google account to an existing password account), and otherwise creates an account
  with a username derived from the email and the display name from the Google profile.
- Accounts created through Google have no password; password login for them fails with the
  same generic "invalid credentials" problem as any wrong password.
- Google sign-in is off unless the API is configured with the Google client ID
  (`AUTH_GOOGLE_CLIENT_ID`); while off the endpoint answers 404 with a problem body.
- Google sign-in counts toward the per-IP login rate limit.
- Web: the login and sign-up pages show Google's own "Continue with Google" / "Sign up with
  Google" button when `VITE_GOOGLE_CLIENT_ID` is set, replacing the inert Facebook buttons. Without
  it they show an inert "Continue with Google" button.
- Configuration and docs: API property and compose variable, web `.env.example`, README setup
  steps for the Google client, and a "Sign in with Google" section in the auth architecture doc.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `user-auth`: adds Google sign-in (token verification, account resolution and creation, disabled
  state), passwordless accounts on login, Google sign-in on the web pages, and the endpoint in the
  public-endpoint list and the login rate limit.
- `web-shell`: the inert provider-login control becomes "Continue with Google" when Google sign-in
  is not configured (it replaces "Log in with Facebook").

## Impact

- API: new public endpoint and request body in `docs/api/openapi.json` (web types regenerated);
  new problem types `/problems/google-login-disabled`, `/problems/invalid-google-credential`,
  `/problems/google-unavailable`.
- Database: migration V14 makes `users.password_hash` nullable and adds `user_identities`.
- Backend code: auth package (controller, service, token verification, account resolution),
  username derivation and display-name fitting in `common`.
- Web: auth pages, a small Google Identity Services loader, env typing.
- External dependency at runtime: Google's JWK set (`https://www.googleapis.com/oauth2/v3/certs`)
  for the API and `https://accounts.google.com/gsi/client` for the browser. No new libraries.
