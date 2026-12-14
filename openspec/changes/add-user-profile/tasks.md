# Tasks

## 1. Schema

- [x] 1.1 Add Flyway migration adding `display_name`, `bio`, `post_count`, `follower_count`, `following_count` (defaults 0, `CHECK >= 0`) to `users` and map them on the user entity; verify the Testcontainers context test passes with `ddl-auto=validate` and a new account row has counts 0 and null texts.

## 2. Read profile

- [x] 2.1 Implement `GET /api/v1/users/{username}` (lowercase lookup, early 404 for impossible usernames, ids as strings); verify with integration tests for another user's profile, mixed-case lookup, unknown username 404 problem+json, and 401 without a token.

## 3. Edit profile

- [x] 3.1 Implement display name and bio normalization/validation in `common` (NFC, strip, CRLF -> LF, control chars, code-point length, empty -> null); verify with parameterized unit tests for 50/51 and 150/151 code points (including emoji), trimming, line breaks in display name rejected and in bio kept.
- [x] 3.2 Implement `PATCH /api/v1/me/profile` with absent-vs-empty semantics returning `ProfileResponse`; verify with integration tests: update display name only keeps bio, empty bio clears to null, invalid input returns 400 field errors and leaves the row unchanged.
- [x] 3.3 Document the profile counter contract and the drift-repair query in `docs/architecture/counters.md`; verify the repair query runs against the local database and returns zero drifted rows on a fresh dataset.

## 4. Web

- [x] 4.1 Regenerate API types and add `useProfile(username)` and `useUpdateProfile()` hooks with cache update/invalidation; verify with a Vitest test that a successful update refreshes the cached profile.
- [x] 4.2 Build the profile page at `/:username` (display-name fallback, pre-line bio, three counts, "Edit profile" only on own profile, "user not found" state) and add the nav link to the own profile; verify with Testing Library tests for own vs other profile, not-found state, and a bio containing HTML rendered literally.
- [x] 4.3 Build `/accounts/edit` (prefilled form, code-point counters, API field errors kept with input, navigate to profile on save); verify with Testing Library tests for successful save and a bio-too-long error.
- [ ] 4.4 Add the Playwright E2E: user A signs up, edits display name and bio, sees them on `/a`; user B (created via API) opens `/A` in mixed case and sees the same values without an edit button; verify it passes locally and in CI.

## 5. Integration check

- [x] 5.1 Run the backend test suite, web unit tests and the auth + profile E2E specs on the local compose stack, and check the OpenAPI document shows both profile endpoints with their problem responses.

## Workflow follow-up

- Archive the change after review (`openspec archive add-user-profile`) and verify `openspec/specs/user-profile/spec.md` was created before `add-media-upload` is archived (it adds "Profile avatar" to this capability).
