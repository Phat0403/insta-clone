# follow-graph Specification

## Purpose

Lets users follow and unfollow other users, keeps every profile's followers and following counts exact, and lists who follows whom so the feed and the social pages can be built on a correct follow graph.

## Requirements

### Requirement: Follow a user
A signed-in user SHALL be able to follow another user by username. Following a user who is already followed SHALL succeed without changing anything. The response SHALL report that the viewer now follows the user and the user's current followers count. Following an unknown username SHALL respond 404 with problem+json.

#### Scenario: First follow
- **WHEN** `bob` follows `ana_dev`, who has 3 followers
- **THEN** the system responds 200 with following state true and followers count 4

#### Scenario: Repeated follow is idempotent
- **WHEN** `bob` already follows `ana_dev` (4 followers) and follows her again
- **THEN** the system responds 200 with following state true and followers count 4

#### Scenario: Unknown user
- **WHEN** `bob` follows `nobody_here`
- **THEN** the system responds 404 with problem+json

### Requirement: Unfollow a user
A signed-in user SHALL be able to unfollow a user by username. Unfollowing a user who is not followed SHALL succeed without changing anything. The response SHALL report that the viewer does not follow the user and the user's current followers count.

#### Scenario: Unfollow
- **WHEN** `bob` follows `ana_dev` (4 followers) and unfollows her
- **THEN** the system responds 200 with following state false and followers count 3

#### Scenario: Repeated unfollow is idempotent
- **WHEN** `bob` does not follow `ana_dev` (3 followers) and unfollows her
- **THEN** the system responds 200 with following state false and followers count 3

### Requirement: No self-follow
A user SHALL NOT be able to follow themselves. The attempt SHALL respond 400 with problem+json and SHALL NOT change any count.

#### Scenario: Follow self
- **WHEN** `ana_dev` tries to follow `ana_dev`
- **THEN** the system responds 400 with problem+json and her followers and following counts are unchanged

### Requirement: Follow counts stay exact
Each user's followers count SHALL equal the number of users currently following them, and following count SHALL equal the number of users they currently follow, at the end of every follow and unfollow request, including when requests run concurrently.

#### Scenario: Concurrent duplicate follows count once
- **WHEN** `bob` sends 10 concurrent follow requests for `ana_dev`, who had 0 followers
- **THEN** `ana_dev` has followers count 1 and `bob` has following count 1

#### Scenario: Mutual concurrent follows
- **WHEN** `ana_dev` follows `bob` while `bob` concurrently follows `ana_dev`
- **THEN** both requests succeed and each user has followers count 1 and following count 1

### Requirement: Followers list
The system SHALL return the users following a given user, most recent follow first, as a cursor-paginated list with default page size 20 and maximum 50. Each entry SHALL contain the user's id (string), username, display name, avatar URL (null when the user has no avatar) and whether the viewer follows that user. An unknown username SHALL respond 404.

#### Scenario: Paginate followers
- **WHEN** 25 users follow `ana_dev` and a client requests her followers without a cursor
- **THEN** the response contains the 20 most recent followers, newest first, and a next cursor
- **AND** requesting with that cursor returns the remaining 5 and no next cursor

#### Scenario: Stable pages while following changes
- **WHEN** a new user follows `ana_dev` between fetching page 1 and page 2
- **THEN** page 2 contains no entry already returned on page 1

#### Scenario: Entries carry avatars
- **WHEN** `bob`, who has an avatar, and `carl`, who has none, follow `ana_dev`
- **THEN** her followers list returns `bob` with the public URL of his avatar and `carl` with a null avatar URL

### Requirement: Following list
The system SHALL return the users a given user follows, most recent follow first, with the same pagination rules and entry fields as the followers list. An unknown username SHALL respond 404.

#### Scenario: List following
- **WHEN** `bob` followed `ana_dev` and then `carl`
- **THEN** `bob`'s following list returns `carl` then `ana_dev`

### Requirement: Pagination input validation
List requests SHALL reject a malformed or tampered cursor and a page size outside 1 to 50 with 400 problem+json.

#### Scenario: Bad cursor
- **WHEN** a client requests a followers list with cursor `not-a-cursor`
- **THEN** the system responds 400 with problem+json

#### Scenario: Page size too large
- **WHEN** a client requests a followers list with limit 51
- **THEN** the system responds 400 with problem+json

### Requirement: Viewer follow state on profile
A profile read SHALL include whether the signed-in viewer follows that user; on the viewer's own profile it SHALL be false.

#### Scenario: Profile shows following
- **WHEN** `bob` follows `ana_dev` and reads her profile
- **THEN** the profile reports that `bob` follows her

### Requirement: Web follow button
On another user's profile the web app SHALL show a "Follow" button when the viewer does not follow them and a "Following" button when they do. Clicking it SHALL toggle the relation and update the button and the followers count immediately, reverting and showing an error if the request fails. The own profile SHALL NOT show the button.

#### Scenario: Follow from the profile page
- **WHEN** `bob` clicks "Follow" on `/ana_dev`, which shows 3 followers
- **THEN** the button changes to "Following" and the page shows 4 followers

#### Scenario: Failed follow is reverted
- **WHEN** the follow request fails
- **THEN** the button returns to "Follow", the count returns to its previous value and an error message is shown

### Requirement: Web followers and following pages
The web app SHALL make the followers and following counts on a profile link to `/{username}/followers` and `/{username}/following`, which list the users with links to their profiles, a follow toggle for users other than the viewer, and load further pages as the user scrolls.

#### Scenario: Open followers page
- **WHEN** a user clicks the followers count on `/ana_dev`
- **THEN** `/ana_dev/followers` lists her followers newest first, each linking to their profile
