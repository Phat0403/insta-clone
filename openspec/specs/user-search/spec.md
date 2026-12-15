# user-search Specification

## Purpose

Lets signed-in users find other users by typing the beginning of a username, returning a short, ranked list fast enough for type-ahead so people can reach profiles and grow their follow graph.

## Requirements

### Requirement: Username prefix search
A signed-in user SHALL be able to search users whose username starts with a query string. Each result SHALL contain the user's id (string), username, display name (or null) and followers count. Search SHALL match usernames only, never display names, emails or bios.

#### Scenario: Prefix matches
- **WHEN** users `ana_dev`, `anabel` and `banana` exist and a user searches for `ana`
- **THEN** the results contain `ana_dev` and `anabel` and do not contain `banana`

#### Scenario: Email is not searchable
- **WHEN** `ana_dev` has email `zed@example.com` and a user searches for `zed`
- **THEN** `ana_dev` is not in the results

### Requirement: Query normalization
The system SHALL trim surrounding whitespace from the query, remove one leading `@` and lowercase it before matching. Characters that act as wildcards in pattern matching SHALL be matched literally. A normalized query containing characters that can never appear in a username SHALL return an empty result.

#### Scenario: Case and at-sign ignored
- **WHEN** a user searches for ` @ANA `
- **THEN** the results are the same as for `ana`

#### Scenario: Underscore matched literally
- **WHEN** users `a_b1` and `axb1` exist and a user searches for `a_`
- **THEN** the results contain `a_b1` and not `axb1`

#### Scenario: Impossible characters
- **WHEN** a user searches for `an%`
- **THEN** the system responds 200 with an empty result

### Requirement: Minimum query length
The normalized query SHALL be at least 2 characters long; a shorter query SHALL be rejected with 400 problem+json. The normalized query SHALL be at most 30 characters; a longer query SHALL return an empty result.

#### Scenario: Single character rejected
- **WHEN** a user searches for `a`
- **THEN** the system responds 400 with problem+json

#### Scenario: Two characters accepted
- **WHEN** a user searches for `an`
- **THEN** the system responds 200 with matching users

### Requirement: Result ranking
Results SHALL be ordered with an exact username match first, then by followers count descending, then by username ascending.

#### Scenario: Exact match first
- **WHEN** `ana` has 2 followers, `ana_dev` has 500 and `anabel` has 10, and a user searches for `ana`
- **THEN** the results are ordered `ana`, `ana_dev`, `anabel`

#### Scenario: Ties broken alphabetically
- **WHEN** `anb` and `ana_x` both have 0 followers and a user searches for `an`
- **THEN** `ana_x` appears before `anb`

### Requirement: Result limit
Search SHALL return at most 10 results by default and SHALL accept a client-requested limit between 1 and 20. A limit outside that range SHALL respond 400 with problem+json. Search results are not paginated.

#### Scenario: Default limit
- **WHEN** 30 usernames start with `user` and a user searches for `user`
- **THEN** exactly 10 results are returned

#### Scenario: Limit too large
- **WHEN** a user searches with limit 21
- **THEN** the system responds 400 with problem+json

### Requirement: Search latency
A search SHALL complete within 100 ms server-side at the 95th percentile against a dataset of 100,000 users with a power-law follower distribution.

#### Scenario: Fast prefix query on a large dataset
- **WHEN** 100,000 users exist and 2-character prefix queries are issued repeatedly
- **THEN** the 95th percentile server-side duration is below 100 ms

### Requirement: Web search box
The web app SHALL provide a search box (see "Web search panel" for where it is shown) that queries as the user types once the input has at least 2 characters (after normalization), waiting for a short pause in typing, and shows results with username and display name. It SHALL show a "No users found" message for an empty result. Results SHALL be selectable by mouse or by arrow keys and Enter, and selecting one SHALL open that user's profile; Escape SHALL close the results.

#### Scenario: Type-ahead to profile
- **WHEN** a user types `ana` in the search box and clicks `ana_dev` in the results
- **THEN** the profile page `/ana_dev` is shown

#### Scenario: Keyboard selection
- **WHEN** a user types `ana`, presses the down arrow and Enter
- **THEN** the profile of the first result is shown

#### Scenario: Too short input does not query
- **WHEN** a user types a single character
- **THEN** no search request is sent and no results are shown

### Requirement: Web search panel
From 768 px wide the search box SHALL be in a panel that slides out from the navigation when the user chooses "Search", with focus moved into the box. The panel SHALL close on Escape, on choosing "Search" again, on a click outside it and after a result is selected. Below 768 px wide the search box SHALL be in the top bar.

#### Scenario: Search panel opens from the navigation
- **WHEN** a user on a 1280 px wide window chooses "Search" in the sidebar
- **THEN** the search panel slides out with the search box focused, and choosing "Search" again closes it

#### Scenario: Phone top bar search
- **WHEN** a user opens the home page in a 390 px wide window
- **THEN** the search box is shown in the top bar
