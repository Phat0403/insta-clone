# Spec Delta

## MODIFIED Requirements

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

## ADDED Requirements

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
