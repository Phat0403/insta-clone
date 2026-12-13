# Proposal

## Why

After sign-up an account is only a username and an email; people need a public identity page that others can visit by username, showing who the person is and how connected they are. Profiles are also the anchor for follows, posts grid, avatar and search results in later changes, so the profile model and its counters must exist first.

## What Changes

- View any user's profile by username (case-insensitive): username, display name, bio, posts count, followers count, following count.
- Edit own display name and bio, with defined length and character rules.
- Stored counter columns (posts, followers, following) on the user row, initialized to 0; later changes keep them current (`add-follow-graph` for followers/following, `add-photo-posts` for posts).
- Web: profile page at `/:username` (own profile shows an "Edit profile" button), edit page at `/accounts/edit`, "user not found" page, navigation link to own profile.
- Tests: unit and Testcontainers integration tests, web unit tests, one Playwright E2E for "edit my profile and see it as another user".

Not included: avatar (added by `add-media-upload` as requirement "Profile avatar" in this capability), profile posts grid (`add-photo-posts`), follow button and lists (`add-follow-graph`).

## Capabilities

### New Capabilities
- `user-profile`: the public profile of a user (identity fields and counts), viewing it by username, and editing one's own display name and bio.

### Modified Capabilities
_None._

## Impact

- Depends on `add-user-auth` (accounts, `users` table, authentication of API calls, web app shell and routing) and transitively on `bootstrap-project-skeleton`.
- Backend: Flyway migration adding `display_name`, `bio`, `post_count`, `follower_count`, `following_count` to `users`; endpoints `GET /api/v1/users/{username}` and `PATCH /api/v1/me/profile`.
- Web: new routes and pages, profile query/mutation hooks.
- Later changes extend this capability or its data: `add-media-upload` (avatar), `add-follow-graph` (follower/following counters and follow state), `add-photo-posts` (posts counter and grid), `add-user-search` (results link to profiles).
