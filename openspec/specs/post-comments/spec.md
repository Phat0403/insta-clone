# post-comments Specification

## Purpose

Lets users write flat, plain-text comments on posts, read them newest first, and remove unwanted ones, with a comment
count shown on every post.

## Requirements

### Requirement: Add a comment
An authenticated user SHALL be able to add a comment to any existing post. The text SHALL be trimmed of leading and trailing whitespace and MUST then contain between 1 and 500 Unicode characters; otherwise the request SHALL fail with 400. The response SHALL be 201 with the comment id, post id, author (id, username, display name, avatar URL), text and creation time.

#### Scenario: Comment added
- **WHEN** a user comments "  Nice shot!  " on another user's post
- **THEN** the response is 201 with the text "Nice shot!" and the user as author

#### Scenario: Blank comment rejected
- **WHEN** a user submits a comment consisting only of spaces
- **THEN** the response is 400 and no comment is created

#### Scenario: Too long comment rejected
- **WHEN** a user submits a comment of 501 characters after trimming
- **THEN** the response is 400 and no comment is created

#### Scenario: Comment on missing post
- **WHEN** a user comments on a post that does not exist or was deleted
- **THEN** the response is 404

### Requirement: Comments are flat plain text
Comments SHALL have no replies or nesting, and comment text SHALL be returned exactly as stored and displayed as plain text, never interpreted as markup.

#### Scenario: Markup shown literally
- **WHEN** a user comments `<b>hi</b>` and another user views the post
- **THEN** the comment is displayed as the literal text `<b>hi</b>`

### Requirement: List comments
The system SHALL list a post's comments newest first using cursor pagination with a default page size of 20 and a maximum of 50, returning an opaque next cursor or null when no more comments exist. Listing comments of a missing or deleted post SHALL return 404; a malformed cursor SHALL return 400.

#### Scenario: Paginated comments
- **WHEN** a post with 30 comments is listed with the default page size and the returned cursor is followed
- **THEN** the first page has the 20 newest comments, the second the remaining 10 with a null cursor, with no duplicates or gaps

#### Scenario: Post without comments
- **WHEN** comments of a post without comments are listed
- **THEN** the response is 200 with an empty list and a null cursor

### Requirement: Delete a comment
A comment SHALL be deletable by its author and by the author of the post it belongs to. Any other user SHALL receive 403 and the comment SHALL remain. A deleted comment SHALL no longer be listed; deleting a missing comment SHALL return 404.

#### Scenario: Comment author deletes
- **WHEN** a user deletes their own comment
- **THEN** the response is 204 and the comment no longer appears in the list

#### Scenario: Post author deletes another user's comment
- **WHEN** the author of a post deletes a comment written by someone else on that post
- **THEN** the response is 204 and the comment no longer appears in the list

#### Scenario: Unrelated user cannot delete
- **WHEN** a user who wrote neither the comment nor the post deletes the comment
- **THEN** the response is 403 and the comment is still listed

### Requirement: Comment count
Each post SHALL expose a comment count equal to the number of its existing comments.

#### Scenario: Count follows add and delete
- **WHEN** a comment is added to a post with 2 comments and then another comment on it is deleted
- **THEN** reads of the post return a comment count of 3 after the add and 2 after the delete

### Requirement: Comments follow their post
When a post is deleted, all of its comments SHALL be deleted with it and SHALL no longer be retrievable.

#### Scenario: Post deleted
- **WHEN** the author deletes a post that has comments
- **THEN** listing that post's comments returns 404 and deleting one of its former comments returns 404

### Requirement: Signed-in access to comments
All comment operations, including listing, SHALL require a valid access token and SHALL return 401 without one.

#### Scenario: Anonymous listing
- **WHEN** a request to list a post's comments has no valid access token
- **THEN** the response is 401
