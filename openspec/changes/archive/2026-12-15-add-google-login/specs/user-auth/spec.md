## ADDED Requirements

### Requirement: Google sign-in
The system SHALL let a visitor sign in by submitting a Google ID token to `POST /api/v1/auth/google`. On success it SHALL start a session exactly as login does (access token, its lifetime, the account id and username, and a refresh token in a new session family, delivered as cookie or body per client platform) and respond 200, whether the account already existed or was just created.

#### Scenario: Google sign-in starts a session
- **WHEN** a web client submits a valid Google ID token for `ana@example.com`
- **THEN** the system responds 200 with an access token, `expiresIn` 900 and the account's id and username
- **AND** the refresh token cookie is set as on login

#### Scenario: Mobile Google sign-in returns the refresh token in the body
- **WHEN** a client identifying itself as mobile submits a valid Google ID token
- **THEN** the response body contains a refresh token and no refresh cookie is set

### Requirement: Google ID token verification
The system SHALL accept a Google ID token only if its RS256 signature verifies against Google's published keys, its issuer is `https://accounts.google.com` or `accounts.google.com`, its audience contains the configured Google client ID, it has not expired (allowing at most one minute of clock skew), and it carries an email marked verified. Any other token SHALL be rejected with 401 problem+json of type `/problems/invalid-google-credential`, without creating or changing any account.

#### Scenario: Token for another application is rejected
- **WHEN** a client submits a correctly signed Google ID token whose audience is a different client ID
- **THEN** the system responds 401 with problem type `/problems/invalid-google-credential`
- **AND** no account is created

#### Scenario: Expired, foreign-issuer, unverified or forged tokens are rejected
- **WHEN** a client submits a Google ID token that expired, was issued by another issuer, has `email_verified` false, has no email, or whose signature does not verify
- **THEN** the system responds 401 with problem type `/problems/invalid-google-credential` and sets no refresh cookie

#### Scenario: Google keys unavailable
- **WHEN** a client submits a Google ID token and Google's published keys cannot be fetched
- **THEN** the system responds 503 with problem type `/problems/google-unavailable`

### Requirement: Google account resolution
The system SHALL resolve a verified Google sign-in to an account in this order: the account already linked to that Google account id; otherwise the account whose email equals the token's email (case-insensitive), which SHALL then be linked to the Google account id; otherwise a newly created account linked to it. A Google account id SHALL be linked to at most one account, and a later sign-in SHALL resolve by the link even if the Google email changed.

#### Scenario: Repeat sign-in returns the same account
- **WHEN** a Google account already used to sign in signs in again, now with a different email
- **THEN** the system signs in the same account and creates no new one

#### Scenario: Existing password account is linked by email
- **WHEN** an account with email `ana@example.com` and a password exists and the Google account with verified email `Ana@Example.com` signs in for the first time
- **THEN** the system signs in that existing account and links the Google account to it
- **AND** password login for that account keeps working

### Requirement: Account creation from Google
An account created by Google sign-in SHALL get the token's email, a display name from the token's name (normalized like a display name and cut to 50 characters; none if empty), no password, and a username derived from the email's local part: text after `+` dropped, lowercased, accents removed, other characters outside the username alphabet dropped, consecutive periods collapsed, leading and trailing periods removed, cut to 30 characters.

#### Scenario: Username and display name from the Google profile
- **WHEN** a new Google account with email `Ana.Dev+pics@gmail.com` and name `Ana Dev` signs in and no account uses `ana.dev`
- **THEN** an account is created with username `ana.dev`, email `ana.dev+pics@gmail.com` and display name `Ana Dev`

#### Scenario: Taken or reserved username gets a number
- **WHEN** the derived username `ana.dev` is taken (or reserved) and `ana.dev1` is free
- **THEN** the new account gets username `ana.dev1`

#### Scenario: Too short local part
- **WHEN** the email's local part yields fewer than 3 username characters, such as `ab@example.com`
- **THEN** the derived username is prefixed with `user_`, giving `user_ab`

### Requirement: Google sign-in can be disabled
Google sign-in SHALL be enabled only when a Google client ID is configured. While no client ID is configured, `POST /api/v1/auth/google` SHALL respond 404 with problem type `/problems/google-login-disabled` without inspecting the submitted token, and the rest of authentication SHALL work unchanged.

#### Scenario: Not configured
- **WHEN** no Google client ID is configured and a client submits any Google ID token
- **THEN** the system responds 404 with problem type `/problems/google-login-disabled`

### Requirement: Web Google sign-in
When the web app is built with a Google client ID, the login and sign-up pages SHALL show Google's sign-in button ("Continue with Google" on login, "Sign up with Google" on sign-up) matching the light or dark appearance. Choosing a Google account SHALL sign the visitor in through the API and navigate as after login. Without a client ID the pages SHALL show an inert "Continue with Google" button and load nothing from Google.

#### Scenario: Sign in with Google from the login page
- **WHEN** a signed-out visitor on `/login?next=/ana_dev` completes Google's sign-in popup
- **THEN** the web app sends the Google credential to the API and shows `/ana_dev` signed in

#### Scenario: Google sign-in error is shown
- **WHEN** the API rejects the Google credential
- **THEN** the page shows the API's error message and stays on the same page

#### Scenario: Not configured on the web
- **WHEN** the web app was built without a Google client ID and a visitor opens the login page
- **THEN** an inert "Continue with Google" button is shown and no Google script is requested

## MODIFIED Requirements

### Requirement: Login failure does not reveal account existence
A failed login SHALL respond 401 with the same problem type and message whether the identifier is unknown or the password is wrong, and SHALL take comparable time in both cases. An account without a password (created through Google sign-in) SHALL fail password login the same way, whatever password is submitted.

#### Scenario: Wrong password
- **WHEN** a user logs in with an existing username and a wrong password
- **THEN** the system responds 401 with a generic "invalid credentials" problem

#### Scenario: Unknown identifier
- **WHEN** someone logs in with an identifier that matches no account
- **THEN** the system responds 401 with the same generic "invalid credentials" problem

#### Scenario: Account without a password
- **WHEN** someone logs in with the username of an account created through Google sign-in and any password
- **THEN** the system responds 401 with the same generic "invalid credentials" problem

### Requirement: Access token authentication
Access tokens SHALL be signed JWTs identifying the account and SHALL expire 15 minutes after issuance. Every API endpoint except sign-up, login, Google sign-in, refresh, logout and health endpoints SHALL require a valid, unexpired access token in an `Authorization: Bearer` header and SHALL respond 401 with problem+json otherwise.

#### Scenario: Valid token is accepted
- **WHEN** a client calls `GET /api/v1/me` with a valid access token
- **THEN** the system responds 200

#### Scenario: Missing token is rejected
- **WHEN** a client calls `GET /api/v1/me` without an `Authorization` header
- **THEN** the system responds 401 with problem+json

#### Scenario: Expired or tampered token is rejected
- **WHEN** a client calls a protected endpoint with an access token issued more than 15 minutes ago or with an altered signature
- **THEN** the system responds 401 with problem+json

### Requirement: Login rate limit
The system SHALL limit login attempts to 10 per minute per client IP address and to 5 failed attempts per 15 minutes per normalized identifier. Google sign-in requests SHALL count toward the same per-IP limit. Requests over the limit SHALL respond 429 with problem+json and a `Retry-After` header, without checking the credentials. Limits SHALL be configurable.

#### Scenario: Too many failed attempts for one account
- **WHEN** 5 failed logins for identifier `ana_dev` happened in the last 15 minutes and a sixth login for `ana_dev` arrives
- **THEN** the system responds 429 with a `Retry-After` header even if the password is correct

#### Scenario: Too many attempts from one IP
- **WHEN** one IP address sends an 11th login request within one minute
- **THEN** the system responds 429 with a `Retry-After` header

#### Scenario: Google sign-in shares the IP limit
- **WHEN** one IP address sent 10 login or Google sign-in requests within one minute and sends another Google sign-in
- **THEN** the system responds 429 with a `Retry-After` header without verifying the Google token

### Requirement: Web sign-up and login pages
The web app SHALL provide sign-up and login pages that show field-level validation errors returned by the API, and on success navigate to the home page. Both pages SHALL also offer Google sign-in as described in "Web Google sign-in".

#### Scenario: Sign up from the web
- **WHEN** a visitor fills the sign-up page with valid values and submits
- **THEN** the home page is shown with the user's username in the navigation

#### Scenario: Field error shown
- **WHEN** a visitor submits the sign-up page with a username that is taken
- **THEN** the page shows the error next to the username field and stays on the sign-up page
