# Spec Delta

## MODIFIED Requirements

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
