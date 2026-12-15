# Tasks

## 1. API

- [x] 1.1 Join the avatar media in the follow list query and return `avatarUrl` on `UserListItem` (public URL, null without avatar); verify with a `FollowIT` test where one follower has an avatar and one has none.
- [x] 1.2 Update the OpenAPI snapshot and regenerate `web/src/api/schema.d.ts`; verify `OpenApiSnapshotIT` passes.

## 2. Web

- [x] 2.1 Show avatars in the followers/following rows (initial as fallback); verify with a `follow.test.tsx` case rendering a row's profile picture.
- [x] 2.2 Load the signed-in user's profile in the navigation so the sidebar and tab bar show their avatar on every page; verify Vitest and the E2E suite pass.

## Workflow follow-up

- Archive after merge (`openspec archive add-avatars-to-follow-lists`).
