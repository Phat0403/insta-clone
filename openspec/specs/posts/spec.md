# posts Specification

## Purpose

Lets users publish photo posts (a carousel of 1 to 10 images with a caption), view and delete them, and browse any
user's posts as a profile grid.

## Requirements

### Requirement: Create photo post
An authenticated user SHALL be able to create a post from 1 to 10 distinct media items plus an optional caption. The post SHALL keep the media in the order given, record the author and creation time, and the response SHALL be 201 with the full post representation.

#### Scenario: Carousel post created
- **WHEN** a user creates a post with three of their uploaded media ids in the order B, A, C and caption "Sunset"
- **THEN** the response is 201 with a post id string, the caption "Sunset", and media in the order B, A, C

#### Scenario: Author post count increases
- **WHEN** a user with 4 posts creates a post
- **THEN** their profile shows a posts count of 5

#### Scenario: Post without caption
- **WHEN** a user creates a post with one uploaded media id and no caption
- **THEN** the response is 201 and the post caption is empty

#### Scenario: Wrong number of media
- **WHEN** a user creates a post with zero media ids, more than 10 media ids, or a repeated media id
- **THEN** the response is 400 and no post is created

### Requirement: Post media eligibility
Every media item in a new post SHALL be owned by the author, be `UPLOADED`, and not be attached to another post or avatar; otherwise the whole request SHALL fail without creating a post or attaching any media. Media not owned by the author or missing SHALL yield 404; pending or already attached media SHALL yield 409.

#### Scenario: Pending media rejected
- **WHEN** a user creates a post including a media item that is still `PENDING`
- **THEN** the response is 409, no post is created and none of the listed media becomes attached

#### Scenario: Another user's media rejected
- **WHEN** a user creates a post including a media id owned by another user
- **THEN** the response is 404 and no post is created

#### Scenario: Media reused
- **WHEN** a user creates a post including a media item already attached to one of their posts
- **THEN** the response is 409 and no post is created

### Requirement: Caption length
A caption SHALL contain at most 2,200 Unicode characters (code points) and SHALL be stored and returned exactly as submitted; longer captions SHALL be rejected with 400.

#### Scenario: Maximum caption accepted
- **WHEN** a user creates a post whose caption has exactly 2,200 characters including emoji
- **THEN** the post is created and returns the caption unchanged

#### Scenario: Caption too long
- **WHEN** a user creates a post whose caption has 2,201 characters
- **THEN** the response is 400 identifying the caption and no post is created

### Requirement: Post visibility after creation
A post SHALL be created in the PROCESSING state and SHALL become visible to users other than its author only after it transitions to PUBLISHED. A post that transitions to FAILED SHALL never become visible to other users. The author SHALL see their own PROCESSING and FAILED posts, including their state, on the next request after the create-post request succeeds.

#### Scenario: Post visible immediately
- **WHEN** a user creates a post with uploaded media and the request succeeds
- **THEN** the post appears first in the author's profile grid on the next request, with state PROCESSING, and other users do not see it yet

#### Scenario: Author sees the processing post
- **WHEN** a user creates a post with uploaded media and the request succeeds
- **THEN** the post appears first in the author's profile grid on the next request with the state PROCESSING

#### Scenario: Others do not see a processing post
- **WHEN** another user views the author's profile grid, home feed or the post by id while the post is PROCESSING
- **THEN** the post is absent from the grid and feed and the post-by-id request returns not found

#### Scenario: Visible to others after publishing
- **WHEN** processing of the post succeeds and the post transitions to PUBLISHED
- **THEN** other users see the post in the author's profile grid and the author's followers see it in their home feeds on their next request

#### Scenario: No interactions before publishing
- **WHEN** another user tries to like or comment on a post that is PROCESSING or FAILED
- **THEN** the request returns not found and no like or comment is recorded

#### Scenario: Failed post stays private
- **WHEN** processing of the post fails and the post transitions to FAILED
- **THEN** other users never see the post, and the author sees it with the state FAILED until they delete it

### Requirement: View single post
Any authenticated user SHALL be able to read a post by id, receiving its id, author (id, username, display name, avatar URL), caption, ordered media with public URLs, and creation time. Unknown or deleted post ids SHALL return 404.

#### Scenario: Post viewed by another user
- **WHEN** a signed-in user requests a post created by someone else
- **THEN** the response is 200 with the author, caption, ordered media URLs and creation time

#### Scenario: Unknown post
- **WHEN** a user requests a post id that does not exist
- **THEN** the response is 404

### Requirement: Delete own post
The author of a post SHALL be able to delete it. After deletion the post SHALL no longer be returned by any read, and its media SHALL become unattached so that unattached-media cleanup removes them. A user who is not the author SHALL receive 403 and the post SHALL remain.

#### Scenario: Author deletes post
- **WHEN** the author deletes their post
- **THEN** the response is 204, reading the post returns 404, it no longer appears in the profile grid, its media are unattached, and the author's profile posts count decreases by one

#### Scenario: Non-author cannot delete
- **WHEN** a user deletes a post authored by someone else
- **THEN** the response is 403 and the post is still readable

#### Scenario: Deleting a missing post
- **WHEN** the author deletes a post that was already deleted
- **THEN** the response is 404

### Requirement: Profile grid
The system SHALL list a user's posts by username, newest first, each with the post id, the first media URL, and the media count, using cursor pagination with a default page size of 20 and a maximum of 50. Each page SHALL return an opaque next cursor, or null when there are no more posts. An unknown username SHALL return 404.

#### Scenario: Paginated grid
- **WHEN** a user with 25 posts is listed with the default page size and the returned cursor is then followed
- **THEN** the first page has the 20 newest posts, the second page has the remaining 5 and a null cursor, with no duplicates or gaps

#### Scenario: Page size capped
- **WHEN** a client requests a page size of 100
- **THEN** the response is 400, as for every other list (page size 1 to 50)

#### Scenario: User without posts
- **WHEN** the grid of a user with no posts is requested
- **THEN** the response is 200 with an empty list and a null cursor

#### Scenario: Invalid cursor
- **WHEN** a client sends a cursor that was not produced by the system
- **THEN** the response is 400

### Requirement: Authenticated access to posts
All post operations, including reads, SHALL require a valid access token; requests without one SHALL receive 401.

#### Scenario: Anonymous read rejected
- **WHEN** a request for a single post or a profile grid has no valid access token
- **THEN** the response is 401
