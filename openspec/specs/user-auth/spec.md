# user-auth Specification

## Purpose

Lets people create an account with email, username and password, sign in and out, and keeps their session alive securely so every other feature can act on behalf of an authenticated user.

## Requirements

### Requirement: Account sign-up
The system SHALL let a visitor create an account by submitting an email, a username and a password that satisfy the email, username and password rules. On success the system SHALL create the account, start a session for it (access token plus refresh token, as on login) and return the new account's id and username. Account ids SHALL be serialized as strings.

#### Scenario: Successful sign-up
- **WHEN** a visitor submits email `ana@example.com`, username `ana.dev` and password `correct horse battery`
- **THEN** the system responds 201 with the account id (a string), username `ana.dev` and an access token
- **AND** a refresh token is issued for the session

#### Scenario: Invalid input is rejected with field errors
- **WHEN** a visitor submits a sign-up request where the username and password both break their rules
- **THEN** the system responds 400 with a problem+json body listing an error for each invalid field
- **AND** no account is created

### Requirement: Username rules
A username SHALL be 3 to 30 characters long and contain only lowercase letters `a-z`, digits `0-9`, period `.` and underscore `_`. It SHALL NOT start or end with a period and SHALL NOT contain two consecutive periods. Uppercase letters in submitted usernames SHALL be converted to lowercase before validation, so usernames are unique case-insensitively. Usernames SHALL NOT change after sign-up.

#### Scenario: Uppercase input is normalized
- **WHEN** a visitor signs up with username `Ana_Dev`
- **THEN** the account is created with username `ana_dev`

#### Scenario: Case-insensitive duplicate is rejected
- **WHEN** an account `ana_dev` exists and a visitor signs up with username `ANA_DEV`
- **THEN** the system responds 409 with a problem+json body stating the username is taken

#### Scenario: Invalid characters or shape are rejected
- **WHEN** a visitor signs up with username `ab`, `ana-dev`, `.ana`, `ana.` or `an..a`
- **THEN** the system responds 400 with a field error for the username

### Requirement: Reserved usernames
The system SHALL reject usernames on a reserved list that collide with application routes or imply staff identity (at least `admin`, `api`, `accounts`, `login`, `logout`, `signup`, `settings`, `search`, `explore`, `me`, `p`, `support`, `help`, `instagram`).

#### Scenario: Reserved username is rejected
- **WHEN** a visitor signs up with username `settings`
- **THEN** the system responds 400 with a field error stating the username is not available

### Requirement: Email rules
An email SHALL be at most 254 characters, contain exactly one `@` with a non-empty local part and a domain containing a dot, and be unique case-insensitively. Emails SHALL be stored lowercase. Emails SHALL NOT be verified.

#### Scenario: Duplicate email is rejected
- **WHEN** an account with email `ana@example.com` exists and a visitor signs up with `Ana@Example.com`
- **THEN** the system responds 409 with a problem+json body stating the email is already registered

#### Scenario: Malformed email is rejected
- **WHEN** a visitor signs up with email `ana.example.com`
- **THEN** the system responds 400 with a field error for the email

### Requirement: Password policy
A password SHALL be 8 to 128 characters long (counted as Unicode code points). The system SHALL reject passwords that equal the username or the email (case-insensitive) and passwords on a bundled list of common passwords. The system SHALL NOT impose character-class composition rules.

#### Scenario: Too short password is rejected
- **WHEN** a visitor signs up with password `abc1234`
- **THEN** the system responds 400 with a field error stating the minimum length

#### Scenario: Common password is rejected
- **WHEN** a visitor signs up with password `password123`
- **THEN** the system responds 400 with a field error stating the password is too common

#### Scenario: Long passphrase without symbols is accepted
- **WHEN** a visitor signs up with password `correct horse battery` and otherwise valid fields
- **THEN** the account is created

### Requirement: Password storage
The system SHALL store passwords only as salted Argon2id hashes. Plaintext passwords and password hashes SHALL never be returned by any API response or written to logs.

#### Scenario: Stored credential is a hash
- **WHEN** an account is created with password `correct horse battery`
- **THEN** the stored credential is an Argon2id hash string that does not contain the plaintext password

#### Scenario: Responses never expose credentials
- **WHEN** any auth or account endpoint responds
- **THEN** the response body contains neither the password nor its hash

### Requirement: Login
The system SHALL let a user log in with their username or email (case-insensitive) and password. On success it SHALL return an access token and its lifetime in seconds, the account id and username, and issue a new refresh token that starts a new session family.

#### Scenario: Login with username
- **WHEN** user `ana_dev` logs in with identifier `Ana_Dev` and the correct password
- **THEN** the system responds 200 with an access token, `expiresIn` 900 and username `ana_dev`
- **AND** a refresh token is issued

#### Scenario: Login with email
- **WHEN** the same user logs in with identifier `ana@example.com` and the correct password
- **THEN** the system responds 200 with an access token

### Requirement: Login failure does not reveal account existence
A failed login SHALL respond 401 with the same problem type and message whether the identifier is unknown or the password is wrong, and SHALL take comparable time in both cases.

#### Scenario: Wrong password
- **WHEN** a user logs in with an existing username and a wrong password
- **THEN** the system responds 401 with a generic "invalid credentials" problem

#### Scenario: Unknown identifier
- **WHEN** someone logs in with an identifier that matches no account
- **THEN** the system responds 401 with the same generic "invalid credentials" problem

### Requirement: Access token authentication
Access tokens SHALL be signed JWTs identifying the account and SHALL expire 15 minutes after issuance. Every API endpoint except sign-up, login, refresh, logout and health endpoints SHALL require a valid, unexpired access token in an `Authorization: Bearer` header and SHALL respond 401 with problem+json otherwise.

#### Scenario: Valid token is accepted
- **WHEN** a client calls `GET /api/v1/me` with a valid access token
- **THEN** the system responds 200

#### Scenario: Missing token is rejected
- **WHEN** a client calls `GET /api/v1/me` without an `Authorization` header
- **THEN** the system responds 401 with problem+json

#### Scenario: Expired or tampered token is rejected
- **WHEN** a client calls a protected endpoint with an access token issued more than 15 minutes ago or with an altered signature
- **THEN** the system responds 401 with problem+json

### Requirement: Current account
The system SHALL expose `GET /api/v1/me` returning the authenticated account's id, username and email.

#### Scenario: Read own account
- **WHEN** user `ana_dev` calls `GET /api/v1/me` with a valid access token
- **THEN** the response contains her id as a string, username `ana_dev` and email `ana@example.com`

### Requirement: Web refresh token cookie
For web clients the system SHALL deliver the refresh token only in a cookie that is `HttpOnly`, `Secure`, `SameSite=Strict` and whose path is restricted to the auth endpoints, and SHALL NOT include it in the response body. Web refresh and logout SHALL read the refresh token from that cookie.

#### Scenario: Cookie attributes on login
- **WHEN** a web client logs in successfully
- **THEN** the response sets the refresh token cookie with `HttpOnly`, `Secure`, `SameSite=Strict` and `Path=/api/v1/auth`
- **AND** the response body contains no refresh token

### Requirement: Mobile refresh token in body
For a client that identifies itself as a native mobile client, the system SHALL return the refresh token in the response body instead of a cookie, and SHALL accept the refresh token in the request body of refresh and logout.

#### Scenario: Mobile login returns token in body
- **WHEN** a client identifying itself as mobile logs in successfully
- **THEN** the response body contains a refresh token and no refresh cookie is set

### Requirement: Refresh token rotation
Refresh tokens SHALL be opaque random values stored server-side only as hashes. A successful refresh SHALL return a new access token and a new refresh token in the same session family, and SHALL mark the presented refresh token as used so it cannot be used again.

#### Scenario: Successful refresh rotates the token
- **WHEN** a client presents a valid, unused refresh token
- **THEN** the system responds 200 with a new access token and a new refresh token different from the presented one

#### Scenario: Unknown refresh token
- **WHEN** a client presents a refresh token the system never issued, or presents none
- **THEN** the system responds 401 with problem+json

### Requirement: Refresh token reuse detection
If an already-used refresh token is presented again, the system SHALL treat it as theft: it SHALL revoke every refresh token in that session family, respond 401, and record a security event in the logs. Other session families of the same user SHALL stay valid.

#### Scenario: Replay of a rotated token revokes the family
- **WHEN** refresh token R1 was rotated into R2 and a client presents R1 again
- **THEN** the system responds 401
- **AND** a subsequent refresh with R2 also responds 401

#### Scenario: Other sessions survive
- **WHEN** a family on one device is revoked because of reuse
- **THEN** a refresh token from another login of the same user still refreshes successfully

### Requirement: Refresh token expiry
Each refresh token SHALL expire 30 days after it was issued. An expired refresh token SHALL be rejected with 401.

#### Scenario: Expired refresh token
- **WHEN** a client presents an unused refresh token issued more than 30 days ago
- **THEN** the system responds 401 with problem+json

### Requirement: Logout
Logout SHALL revoke the refresh token family of the presented refresh token, and for web clients clear the refresh cookie. Logout SHALL respond 204 even when no valid refresh token is presented. Already-issued access tokens remain valid until they expire.

#### Scenario: Logout ends the session
- **WHEN** a web client logs out
- **THEN** the system responds 204 and the refresh cookie is cleared
- **AND** a later refresh with the old refresh token responds 401

#### Scenario: Logout without a session
- **WHEN** a client calls logout without any refresh token
- **THEN** the system responds 204

### Requirement: Login rate limit
The system SHALL limit login attempts to 10 per minute per client IP address and to 5 failed attempts per 15 minutes per normalized identifier. Requests over the limit SHALL respond 429 with problem+json and a `Retry-After` header, without checking the credentials. Limits SHALL be configurable.

#### Scenario: Too many failed attempts for one account
- **WHEN** 5 failed logins for identifier `ana_dev` happened in the last 15 minutes and a sixth login for `ana_dev` arrives
- **THEN** the system responds 429 with a `Retry-After` header even if the password is correct

#### Scenario: Too many attempts from one IP
- **WHEN** one IP address sends an 11th login request within one minute
- **THEN** the system responds 429 with a `Retry-After` header

### Requirement: Sign-up rate limit
The system SHALL limit sign-up requests to 5 per hour per client IP address, configurable. Requests over the limit SHALL respond 429 with problem+json and a `Retry-After` header and SHALL NOT create an account.

#### Scenario: Sign-up flood is throttled
- **WHEN** one IP address sends a 6th sign-up request within one hour
- **THEN** the system responds 429 and no account is created

### Requirement: Web sign-up and login pages
The web app SHALL provide sign-up and login pages that show field-level validation errors returned by the API, and on success navigate to the home page.

#### Scenario: Sign up from the web
- **WHEN** a visitor fills the sign-up page with valid values and submits
- **THEN** the home page is shown with the user's username in the navigation

#### Scenario: Field error shown
- **WHEN** a visitor submits the sign-up page with a username that is taken
- **THEN** the page shows the error next to the username field and stays on the sign-up page

### Requirement: Web session persistence
The web app SHALL keep the access token only in memory, refresh it before or when it expires without user action, and restore the session on page reload using the refresh cookie. Concurrent refreshes from several tabs SHALL NOT trigger reuse detection.

#### Scenario: Reload keeps the user signed in
- **WHEN** a signed-in user reloads the page
- **THEN** the user is still signed in without entering credentials

#### Scenario: Expired access token is refreshed transparently
- **WHEN** an API call fails with 401 because the access token expired and the refresh cookie is valid
- **THEN** the web app refreshes once, retries the call, and the user sees no error

### Requirement: Web protected routes
The web app SHALL redirect unauthenticated visitors who open a protected page to the login page and return them to the originally requested page after login. "Log out" SHALL be reachable from the navigation's More menu at every screen size, and logout SHALL return the user to the login page.

#### Scenario: Redirect to login and back
- **WHEN** a signed-out visitor opens `/ana_dev`
- **THEN** the login page is shown, and after logging in the visitor lands on `/ana_dev`

#### Scenario: Logout from the web
- **WHEN** a signed-in user opens the More menu and clicks "Log out"
- **THEN** the login page is shown and reloading the page does not restore the session
