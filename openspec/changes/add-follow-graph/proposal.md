# Proposal

## Why

A social feed only makes sense once users can choose whom to follow. The follow graph is the input of the home feed (naive now, hybrid fan-out later), of the synthetic power-law dataset and of the load tests, so it has to exist, with correct stored counters, before any of those changes.

## What Changes

- Follow and unfollow another user by username; both operations are idempotent; following yourself is rejected.
- Followers and following counters on profiles are kept exactly in step with follow relations, including under concurrent requests.
- Cursor-paginated followers and following lists for any user, newest relation first.
- Profiles and list entries tell the viewer whether they already follow that user.
- Web: Follow/Following button on other users' profiles with instant count updates, followers and following pages reachable from the profile counts.
- Tests: unit and Testcontainers integration tests (including concurrency), web unit tests, one Playwright E2E for follow -> see in lists -> unfollow.

## Capabilities

### New Capabilities
- `follow-graph`: directed follow relations between users, follow/unfollow semantics, follower/following counts, followers/following lists and the viewer's follow state.

### Modified Capabilities
_None._

## Impact

- Depends on `add-user-profile` (profile endpoint and the `follower_count`/`following_count` columns it creates, profile web page) and transitively on `add-user-auth`.
- Backend: Flyway migration for the `follows` table and indexes; endpoints `PUT`/`DELETE /api/v1/users/{username}/follow`, `GET /api/v1/users/{username}/followers`, `GET /api/v1/users/{username}/following`; `followedByMe` added to the profile response.
- Web: follow button, followers/following routes, cache updates.
- Consumed later by `add-naive-home-feed` (followee set), `add-synthetic-data-generator` (bulk follows), `add-user-search` ordering by follower count, and `add-fanout-timelines` (follow backfill / unfollow filtering).
