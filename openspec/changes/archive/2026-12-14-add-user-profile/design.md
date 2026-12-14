# Design

## Context

See proposal.md for motivation and specs/user-profile/spec.md for behavior. `add-user-auth` provides the `users` table (lowercase `username varchar(30) COLLATE "C"` unique), Bearer authentication on every non-auth endpoint, `GET /api/v1/me`, the problem+json conventions (`/problems/validation` with `errors[]`) and the authenticated web shell with `RequireAuth`. The plan stores counters on rows and makes all accounts public.

## Goals / Non-Goals

**Goals:**
- One profile read = one primary-key-style row lookup (no `COUNT(*)` on followers or posts).
- A stable profile response shape that later changes extend without breaking (avatar, follow state).

**Non-Goals:**
- Avatar (owned by `add-media-upload`, which adds `users.avatar_media_id` and `avatarUrl` to the profile response; this change must not create that column).
- Username change, website/links, pronouns, private profiles.
- Profile posts grid (`add-photo-posts`) and follow button/lists (`add-follow-graph`).
- Unauthenticated (logged-out) profile viewing.

## Decisions

### D1. Profile data lives on `users`
Flyway migration adds `display_name varchar(50) null`, `bio varchar(150) null`, `post_count int not null default 0`, `follower_count int not null default 0`, `following_count int not null default 0`, each counter with `CHECK (>= 0)`. Postgres `varchar(n)` counts characters (code points), matching the spec. Counters are created here so the profile shape is complete from day one; `add-follow-graph` maintains follower/following and `add-photo-posts` maintains `post_count`, both in the same transaction as the domain change.
*Alternative:* separate `profiles` table (1:1). Rejected: always read together with the user; an extra join and entity for no gain. *Alternative:* compute counts with `COUNT(*)`. Rejected by the plan (counters stored on rows) and by cost for users with many followers.

### D2. Endpoints and payloads
- `GET /api/v1/users/{username}` -> `ProfileResponse { id: string, username, displayName: string|null, bio: string|null, postCount, followerCount, followingCount }`. The path value is lowercased before lookup; usernames that cannot be valid (fail the username regex) return 404 without a query.
- `PATCH /api/v1/me/profile` with JSON `{ displayName?, bio? }`. Absent key = unchanged, `""` = clear (stored null). A plain DTO with a "field present" tracker (Jackson `JsonNullable` or reading a `JsonNode`) distinguishes absent from empty. Responds 200 with `ProfileResponse`.
Editing goes through `/me` rather than `/users/{username}`, so there is no way to address another user and no ownership check to get wrong.
Later changes add fields to `ProfileResponse` (`avatarUrl` by `add-media-upload`, `followedByMe` by `add-follow-graph`); clients must tolerate new fields.

### D3. Text normalization
Server-side: Unicode NFC normalize, trim (`String.strip()`), convert `\r\n`/`\r` to `\n` in bio, reject control characters (`Character.getType == CONTROL`) except `\n` in bio, enforce length by `codePointCount`, empty -> null. Implemented as reusable validators in `common`. The web form counts code points with `[...value].length` so its counter matches the server.

### D4. Web
Routes inside `RequireAuth`: `/:username` (profile) and `/accounts/edit`. `accounts` is a reserved username (from `add-user-auth`), so the static route never collides with a profile. TanStack Query key `['profile', username]`; the edit mutation updates the cache for the own username and invalidates it. React renders text via JSX text nodes only (no `dangerouslySetInnerHTML`); bio uses CSS `white-space: pre-line` for line breaks. Display name falls back to username. Own-profile detection compares the route username with `GET /me` data cached at login.

### D5. Implementation notes
- PATCH reads the body as a Jackson `JsonNode`: a missing key is "unchanged", `""` or `null` clears, a non-string is a 400 field error. OpenAPI documents the body with the `UpdateProfileRequest` schema.
- Impossible usernames (wrong length or characters, checked with `CredentialRules.isWellFormedUsername`) return the same 404 problem (`/problems/user-not-found`) without a query.
- Web: the edit mutation writes the response into the `['profile', username]` cache and also invalidates it, so the profile page shows the saved values at once and then confirms them with the server. The avatar slot shows the username's initial until `add-media-upload`; the profile header and edit form are ported from vibeX `Profile.tsx` / `EditProfile.tsx`.
- `docs/architecture/counters.md` holds the counter contract. Until `follows` and `posts` exist the drift check is "every counter is 0"; the owning changes replace it with recounts.

## Risks / Trade-offs

- [Counter drift if a later change forgets to update counters in the same transaction] -> The counter contract is stated here and in the owning changes; `add-follow-graph` and `add-photo-posts` each test their counter updates. A drift-repair SQL query is documented in `docs/architecture/counters.md` (recompute from source tables).
- [Hot row contention on `users` for very popular accounts (follower_count updates)] -> Acceptable at the measured scale; revisited with load tests in M2.
- [Response shape grows across changes] -> Additive-only fields; generated TypeScript types are regenerated per change.

## Migration Plan

Additive migration: nullable text columns and counters with defaults, safe with existing rows and backward compatible for the previous image. Rollback = previous image; columns remain unused.
