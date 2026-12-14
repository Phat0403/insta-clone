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

### Requirement: Follower feed freshness
When a post is published, it SHALL appear in the home feed of every follower of its author within 30 seconds of publication while the system operates at or below its design load.

#### Scenario: Follower sees a new post within the freshness bound
- **WHEN** user B follows user A and user A publishes a post
- **THEN** user B's home feed includes that post, in newest-first position, no later than 30 seconds after publication

#### Scenario: Unpublished posts are not delivered
- **WHEN** user A creates a post that is still processing or has failed processing
- **THEN** the post does not appear in any follower's home feed

### Requirement: Own post visible immediately
A user's own post SHALL appear in their own home feed on the first feed read after the post is published, without waiting for delivery to followers.

#### Scenario: Author sees own post on next read
- **WHEN** user A's post becomes published and user A reads their home feed immediately afterwards
- **THEN** the first page of user A's home feed contains that post

### Requirement: Unfollowed authors hidden from feed
After a user unfollows another user, the unfollowing user's home feed SHALL NOT include posts by the unfollowed user on any subsequent read.

#### Scenario: Unfollow takes effect on next read
- **WHEN** user B's home feed contains posts by user A and user B unfollows user A
- **THEN** the next read of user B's home feed contains no posts by user A

### Requirement: Follow backfills recent posts
After a user follows another user, the follower's home feed SHALL include the followee's 20 most recent published posts within 30 seconds of the follow, merged in newest-first order with the existing feed.

#### Scenario: New followee's recent posts appear
- **WHEN** user B follows user A, who has 25 published posts
- **THEN** within 30 seconds user B's home feed includes user A's 20 most recent posts in newest-first order among the other entries

#### Scenario: Re-follow does not duplicate entries
- **WHEN** user B unfollows and then follows user A again
- **THEN** each of user A's posts appears at most once in user B's home feed

### Requirement: Inactive user feed rebuilt on read
A user who has not read their home feed for 30 days SHALL still receive a complete and correctly ordered home feed on their next read, equivalent to the feed of an active user with the same follows.

#### Scenario: Returning user gets a correct feed
- **WHEN** a user who has not read their feed for 30 days opens the home feed, and followees published posts during that period
- **THEN** the feed contains those posts newest first, with the same content an always-active user with the same follows would see

#### Scenario: Returning user resumes live delivery
- **WHEN** a returning user has read their feed once and a followee then publishes a new post
- **THEN** the new post appears in the returning user's feed within 30 seconds

### Requirement: Duplicate-free feed delivery
Each post SHALL appear at most once in a user's home feed across all pages, including when delivery of the post is retried after a failure.

#### Scenario: Retried delivery creates no duplicates
- **WHEN** delivery of a post to followers fails part way and is retried until it succeeds
- **THEN** every follower's home feed contains that post exactly once

### Requirement: Feed recovery after cache loss
If cached feed data is lost (for example a cache restart or eviction), home feed reads SHALL continue to succeed and SHALL return the same content as before the loss, rebuilt from durable storage.

#### Scenario: Cache flushed
- **WHEN** all cached feed data is deleted and a user reads their home feed
- **THEN** the request succeeds and returns the posts of the user and their followees newest first, without errors or missing recent posts

### Requirement: Feed pagination beyond cached window
Paging through the home feed SHALL continue past the most recent 300 entries, returning older posts in newest-first order with no gaps or duplicates at the boundary.

#### Scenario: Paging past 300 entries
- **WHEN** a user whose followees have 400 published posts pages through the whole home feed with page size 50
- **THEN** the pages together return all 400 posts exactly once in newest-first order
