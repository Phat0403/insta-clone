# Proposal

## Why

The followers and following lists show each user's initial instead of their photo, because list entries carry no avatar. The Instagram-style redesign made the gap obvious next to search results and comments, which do show avatars.

## What Changes

- Followers and following list entries include the user's avatar URL (null when the user has none), the same public URL the profile and search results return.
- The web followers/following pages show the avatar, falling back to the initial.
- The web navigation loads the signed-in user's profile so their avatar shows in the sidebar and tab bar on every page, not only after the home page loaded it.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `follow-graph`: followers list entries (and so following list entries) include the avatar URL.

## Impact

- API: `UserListItem` gains a required, nullable `avatarUrl` (additive; OpenAPI snapshot and web types regenerated).
- Backend: the follow list query joins the avatar media row; no migration.
- Web: `FollowListPage` and `AppShell`.
