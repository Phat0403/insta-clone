# post-likes Specification

## Purpose

Lets users like and unlike posts and exposes, with every post, how many users like it and whether the requesting user
does.

## Requirements

### Requirement: Like a post
An authenticated user SHALL be able to like any existing post, including their own. Liking SHALL be idempotent: a user likes a post at most once, and repeating the request SHALL succeed without changing the like count. The response SHALL contain the resulting liked state and like count.

#### Scenario: First like
- **WHEN** a user who does not like a post sends a like request for it
- **THEN** the response is 200 with liked state true and the like count increased by one

#### Scenario: Repeated like
- **WHEN** a user who already likes a post sends a like request for it again
- **THEN** the response is 200 with liked state true and the like count unchanged

### Requirement: Unlike a post
An authenticated user SHALL be able to remove their like from a post. Unliking SHALL be idempotent: unliking a post the user does not like SHALL succeed without changing the like count. The response SHALL contain the resulting liked state and like count.

#### Scenario: Unlike
- **WHEN** a user who likes a post sends an unlike request for it
- **THEN** the response is 200 with liked state false and the like count decreased by one

#### Scenario: Unlike without like
- **WHEN** a user who does not like a post sends an unlike request for it
- **THEN** the response is 200 with liked state false and the like count unchanged

### Requirement: Likes require an existing post and a signed-in user
Like and unlike requests for a post that does not exist or was deleted SHALL return 404, and requests without a valid access token SHALL return 401; neither SHALL change any like data.

#### Scenario: Like a deleted post
- **WHEN** a user likes a post that was deleted
- **THEN** the response is 404

#### Scenario: Anonymous like
- **WHEN** a like request has no valid access token
- **THEN** the response is 401 and the like count is unchanged

### Requirement: Like count
Each post SHALL expose a like count equal to the number of users currently liking it, together with whether the requesting user likes it. The like count SHALL reflect each like or unlike within 10 seconds; the requesting user's liked state SHALL reflect their own like or unlike on the very next read.

#### Scenario: Count reflects a new like
- **WHEN** a user likes a post that has 3 likes
- **THEN** subsequent reads of the post return liked state true for that user immediately, and a like count of 4 no later than 10 seconds after the like

#### Scenario: Count reflects an unlike
- **WHEN** a user who likes a post with 4 likes unlikes it
- **THEN** subsequent reads of the post return liked state false for that user immediately, and a like count of 3 no later than 10 seconds after the unlike

#### Scenario: Burst of likes converges exactly
- **WHEN** 500 distinct users like the same post with 0 likes within one second
- **THEN** reads of the post return a like count of 500 no later than 10 seconds after the last like

### Requirement: Concurrent likes are counted exactly
When many users like or unlike the same post concurrently, the like count SHALL equal the number of users liking the post no later than 10 seconds after all requests have completed.

#### Scenario: Parallel likes
- **WHEN** 50 different users like the same post with 0 likes at the same time
- **THEN** no later than 10 seconds after all requests complete the post's like count is 50

### Requirement: Like count recovery
If buffered like-count changes are lost, each affected post's like count SHALL be corrected to the number of users currently liking it within 15 minutes, without any user action.

#### Scenario: Buffer lost before it is applied
- **WHEN** users like a post and the buffered count changes are lost before being applied
- **THEN** within 15 minutes reads of the post return a like count equal to the number of users currently liking it

### Requirement: Likes available without the buffer
Liking and unliking SHALL succeed and keep the like count within the 10-second bound when the like-count buffer is unavailable.

#### Scenario: Liking works while the buffer is unavailable
- **WHEN** the buffer is unavailable and a user likes a post with 3 likes
- **THEN** the like succeeds and reads of the post return liked state true and a like count of 4

### Requirement: Web double-tap to like
In the web app, double-clicking or double-tapping a published post's photo SHALL like the post if the user does not like it yet, and SHALL show a heart animation over the photo either way. It SHALL never unlike. The Like button SHALL then show the liked state and the count SHALL include the like, as with the button.

#### Scenario: Double-tap likes
- **WHEN** a user who does not like a post double-clicks its photo in the feed
- **THEN** a heart animation plays, the Like button shows the liked state and the count increases by one

#### Scenario: Double-tap never unlikes
- **WHEN** a user who already likes a post double-clicks its photo
- **THEN** the heart animation plays and the post stays liked with the same count
