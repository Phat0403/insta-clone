# Proposal

## Why

Without search, a new user can only reach another profile by typing its exact URL, so building a follow graph is impractical. Username prefix search is the Tier 1 discovery mechanism (explore/recommendations are out of scope forever), and it must be fast enough to run as the user types.

## What Changes

- Search users by username prefix (case-insensitive, optional leading `@`), with a minimum query length of 2 characters.
- Results are ranked (exact username match first, then most-followed, then alphabetical) and limited (default 10, maximum 20); no pagination.
- Each result carries id, username, display name and followers count.
- Web: a search box in the top navigation with debounced type-ahead results, keyboard navigation and links to profiles.
- Tests: unit and Testcontainers integration tests (including a query-plan check), web unit tests, one Playwright E2E for "type a prefix -> open the profile".

## Capabilities

### New Capabilities
- `user-search`: finding users by username prefix, query normalization and validation, ranking and result limits, and the web type-ahead experience.

### Modified Capabilities
_None._

## Impact

- Depends on `add-user-profile` (profile page that results link to, display name, `follower_count` column) and transitively on `add-user-auth`; ranking uses follower counts maintained by `add-follow-graph` (if search ships before it, all counts are 0 and ranking falls back to alphabetical order).
- Backend: endpoint `GET /api/v1/search/users`; possibly a Flyway migration adding a prefix-search index on `users.username` if the `add-user-auth` unique index does not serve prefix scans.
- Web: navigation search component.
- Measured later with the synthetic dataset (`add-synthetic-data-generator`, ~100k users).
