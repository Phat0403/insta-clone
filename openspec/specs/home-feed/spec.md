# home-feed Specification

## Purpose

Gives each signed-in user a home feed of recent posts from the accounts they follow and from themselves, newest
first, so they can keep up with the people they care about.

## Requirements

### Requirement: Home feed content
The home feed of a user SHALL contain exactly the existing posts authored by the users they currently follow and by themselves, ordered newest first, and SHALL be cursor-paginated with a default page size of 20 and a maximum of 50, returning an opaque next cursor or null on the last page.

#### Scenario: Followed and own posts included
- **WHEN** user A follows B and C but not D, and posts by A, B, C and D exist
- **THEN** A's feed contains the posts of A, B and C newest first, and none of D's posts

#### Scenario: Paging through the feed
- **WHEN** the feed has 45 eligible posts and the user follows the cursors with the default page size
- **THEN** the pages contain 20, 20 and 5 posts in newest-first order with no duplicates or gaps, and the last page's cursor is null

#### Scenario: New posts between pages
- **WHEN** a followed user publishes a post after the user fetched the first page and before they request the second page with the returned cursor
- **THEN** the second page contains no post from the first page and continues with older posts

#### Scenario: Page size capped
- **WHEN** a user requests the feed with a page size of 200
- **THEN** the response is 400, as for every other list (page size 1 to 50)

#### Scenario: Invalid cursor
- **WHEN** a user requests the feed with a cursor the system did not issue
- **THEN** the response is 400

### Requirement: Feed item content
Each feed item SHALL include the post id, author (id, username, display name, avatar URL), caption, media in carousel order with public URLs, creation time, like count, and whether the reader likes the post.

#### Scenario: Liked state per reader
- **WHEN** a user who liked a followed user's post reads their feed
- **THEN** that item shows the post's current like count and liked state true, while the same post in another follower's feed shows liked state false if they did not like it

### Requirement: Empty feed
A user who follows nobody and has no posts SHALL receive an empty feed with a null cursor and a 200 response, not an error.

#### Scenario: Brand-new user
- **WHEN** a user who just signed up opens their feed
- **THEN** the response is 200 with an empty list and a null cursor

### Requirement: Deleted posts excluded
Deleted posts SHALL never appear in any feed page, including pages requested with a cursor issued before the deletion.

#### Scenario: Post deleted after first page
- **WHEN** a followed user deletes a post that would appear on the reader's second page, after the reader fetched the first page
- **THEN** the second page, requested with the earlier cursor, does not contain the deleted post

### Requirement: Feed page cost independent of page size
Reading one feed page SHALL use a fixed number of database queries regardless of how many posts the page contains or how many distinct authors they have.

#### Scenario: Same query count for small and full pages
- **WHEN** one feed page with 1 post and one with 50 posts from 50 different authors are read
- **THEN** both reads issue the same number of database queries

### Requirement: Signed-in access to the feed
The home feed SHALL only be served to authenticated users, for themselves; requests without a valid access token SHALL return 401.

#### Scenario: Anonymous feed request
- **WHEN** a feed request has no valid access token
- **THEN** the response is 401
