## MODIFIED Requirements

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
