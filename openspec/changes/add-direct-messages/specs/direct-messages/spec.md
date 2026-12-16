# Spec Delta

## Purpose

Lets two users talk privately: 1-to-1 conversations with text and shared posts, message requests from people the
recipient does not follow, read receipts, unread counts, and real-time delivery to every open client.

## ADDED Requirements

### Requirement: One conversation per pair
An authenticated user SHALL be able to open their conversation with another user by username. Each pair of users SHALL have exactly one conversation, whoever opens it and however many requests race: the first open returns 201 with the new conversation, every later open by either user returns 200 with the same one. Opening a conversation with yourself SHALL fail with 400, with an unknown username with 404.

#### Scenario: First open creates the conversation
- **WHEN** a user opens a conversation with another user for the first time
- **THEN** the response is 201 with the conversation, the other user as peer, no last message and no unread messages

#### Scenario: Either side gets the same conversation
- **WHEN** the other user later opens a conversation with the first user
- **THEN** the response is 200 with the same conversation id

#### Scenario: Concurrent opens
- **WHEN** both users open their conversation at the same moment with several requests
- **THEN** exactly one response is 201, all responses carry the same id, and one conversation exists

#### Scenario: Messaging yourself
- **WHEN** a user opens a conversation with their own username
- **THEN** the response is 400 and no conversation is created

### Requirement: Message requests
A conversation SHALL be filed per participant in the Inbox or the Requests folder. The sender's side SHALL be in the Inbox. The recipient's side SHALL be in the Inbox if the recipient follows the sender when a message arrives, otherwise in Requests until the recipient accepts it or replies. Accepting SHALL be idempotent and SHALL return 204.

#### Scenario: Message from someone not followed
- **WHEN** a user sends a message to a user who does not follow them
- **THEN** the conversation is in the sender's Inbox and in the recipient's Requests, not in the recipient's Inbox

#### Scenario: Message from someone followed
- **WHEN** a user sends a message to a user who follows them
- **THEN** the conversation is in the recipient's Inbox

#### Scenario: Accepting a request
- **WHEN** the recipient accepts a conversation in their Requests
- **THEN** the response is 204 and the conversation moves to their Inbox; accepting again also returns 204

#### Scenario: Replying accepts
- **WHEN** the recipient replies to a conversation in their Requests
- **THEN** the conversation moves to their Inbox

### Requirement: List conversations
The system SHALL list the requesting user's conversations in one folder (inbox by default, or requests) ordered by most recent message first, with cursor pagination (default 20, maximum 50) and a null next cursor on the last page. Each entry SHALL carry the peer, the folder, the last message, the viewer's unread count, the peer's read position and the time of last activity. Conversations without messages SHALL NOT be listed.

#### Scenario: Most recent first
- **WHEN** a user with three conversations lists their inbox with a page size of 2 and follows the cursor
- **THEN** the first page holds the two most recently active conversations and the second page the remaining one with a null cursor

#### Scenario: Empty conversation not listed
- **WHEN** a user opens a conversation and sends nothing
- **THEN** neither participant's folders list it

#### Scenario: Unknown folder
- **WHEN** a user lists the folder "archive"
- **THEN** the response is 400

### Requirement: Send a text message
A participant SHALL be able to send a text message. The text SHALL be trimmed of leading and trailing whitespace, keep its inner line breaks, and MUST then contain 1 to 1000 Unicode characters; otherwise the request SHALL fail with 400. Message text SHALL be returned exactly as stored and displayed as plain text, never as markup. A new message SHALL be returned with 201.

#### Scenario: Text sent
- **WHEN** a participant sends "  line one\nline two  "
- **THEN** the response is 201 with kind TEXT and text "line one\nline two"

#### Scenario: Blank or too long text
- **WHEN** a participant sends only whitespace, or 1001 characters after trimming
- **THEN** the response is 400 and no message is stored

### Requirement: Share a post
A participant SHALL be able to send a message referencing a published post instead of text; a request with both text and a post, or neither, SHALL fail with 400, and a missing or unpublished post with 404. A shared post SHALL be shown with its id, author, thumbnail and caption while it is published; once it is deleted or no longer published the message SHALL remain with the post reported as unavailable (null).

#### Scenario: Post shared
- **WHEN** a participant shares a published post
- **THEN** the response is 201 with kind POST_SHARE and the post's id, author and caption

#### Scenario: Shared post deleted
- **WHEN** the author deletes a post that was shared in a conversation
- **THEN** the message is still listed with kind POST_SHARE and a null post

### Requirement: Idempotent sending
Every send SHALL carry a client-generated UUID `clientMessageId`. Sending again with a `clientMessageId` the sender already used in that conversation SHALL return 200 with the original message and SHALL NOT create, count or announce another message, including when the duplicates arrive concurrently. Reusing it in another conversation SHALL fail with 409.

#### Scenario: Retried send
- **WHEN** a participant sends the same clientMessageId twice
- **THEN** the first response is 201, the second is 200 with the same message id, and one message is stored

#### Scenario: Concurrent duplicates
- **WHEN** the same send with one clientMessageId arrives several times at once
- **THEN** exactly one response is 201, all carry the same message id, and one message is stored

### Requirement: Message history
A participant SHALL be able to list a conversation's messages newest first with cursor pagination (default 30, maximum 100) and a null next cursor on the last page. A malformed cursor or page size SHALL return 400.

#### Scenario: Paginated history
- **WHEN** a conversation with 35 messages is listed with the default page size and the cursor is followed
- **THEN** the first page has the 30 newest messages, the second the remaining 5 with a null cursor, with no duplicates or gaps

### Requirement: Only participants see a conversation
Every conversation endpoint SHALL return 404 to an authenticated user who is not one of its two participants, exactly as for a conversation that does not exist, and 401 without authentication.

#### Scenario: Outsider
- **WHEN** a third user reads, lists messages of, sends to, accepts or marks read someone else's conversation
- **THEN** each response is 404 and nothing changes

### Requirement: Read receipts
A participant SHALL be able to mark a conversation read up to one of its messages (204; a message from elsewhere is 400). The read position SHALL never move backwards. The peer SHALL see it as the peer's last read message id, except while the conversation is still in the reader's Requests, so reading a request is not revealed until it is accepted.

#### Scenario: Read position moves forward only
- **WHEN** a participant marks the second of three messages read, then the first
- **THEN** the sender sees the second message as read both times

#### Scenario: Reading a request stays private
- **WHEN** the recipient reads a conversation still in their Requests
- **THEN** the sender sees no read position until the recipient accepts

### Requirement: Unread counts
Each conversation SHALL report the viewer's unread count: the peer's messages newer than the viewer's read position. `GET /api/v1/me/unread` SHALL return how many of the viewer's conversations have unread messages, separately for the Inbox and the Requests folder.

#### Scenario: Counting and clearing
- **WHEN** a user receives three messages in an Inbox conversation and marks the second read
- **THEN** that conversation's unread count is 1 and the inbox count is 1; after marking the third read both are 0

#### Scenario: Requests counted separately
- **WHEN** a user receives a message request
- **THEN** the inbox count is 0 and the requests count is 1

### Requirement: Send rate limit
Message sends SHALL be limited to 30 per user per minute. A send over the limit SHALL fail with 429, a Retry-After header and no message stored. Retries of an already stored message SHALL NOT be limited.

#### Scenario: Limit exceeded
- **WHEN** a user sends more than 30 new messages within one minute
- **THEN** the send over the limit is answered 429 with Retry-After, and a retry of an earlier clientMessageId still returns 200

### Requirement: Real-time socket authentication
An authenticated user SHALL obtain an opaque socket ticket valid for one connection attempt within 30 seconds. The socket at `/api/v1/realtime` SHALL accept a handshake only with an unused, unexpired ticket in the `ticket` query parameter (otherwise 401) and only from an allowed web origin (otherwise 403). Access tokens SHALL NOT be accepted in the socket URL.

#### Scenario: Ticket used once
- **WHEN** a client connects with a ticket and then connects again with the same ticket
- **THEN** the first handshake succeeds and the second is refused with 401

#### Scenario: Expired ticket
- **WHEN** a client connects with a ticket after it expired
- **THEN** the handshake is refused with 401

#### Scenario: Foreign origin
- **WHEN** a page on an origin that is not an allowed web origin opens the socket with a valid ticket
- **THEN** the handshake is refused with 403

### Requirement: Real-time events
Every open socket of both participants SHALL receive a `message.created` event with the message for each new message, `conversation.accepted` when a request is accepted, and `conversation.read` when the peer's read position moves (to the reader's own sockets only while the conversation is in their Requests). Events SHALL reach sockets on any API instance and SHALL be sent only after the change is committed.

#### Scenario: Recipient sees a message without reloading
- **WHEN** a user sends a message while the recipient has the app open
- **THEN** the recipient's sockets, and the sender's other sockets, receive message.created with that message

#### Scenario: Sockets on different instances
- **WHEN** the recipient has sockets on two API instances and the message is sent through one of them
- **THEN** both sockets receive message.created

### Requirement: Typing indicator
A client SHALL be able to send a typing event for a conversation; the server SHALL relay it to the other participant's sockets only if the sender is a participant, and SHALL NOT store it. Clients SHALL send it at most every 3 seconds and stop showing it 5 seconds after the last one.

#### Scenario: Typing relayed
- **WHEN** a participant sends a typing event for their conversation
- **THEN** the other participant receives typing with the conversation and the typist's id, and the typist does not

#### Scenario: Outsider typing ignored
- **WHEN** a user who is not a participant sends a typing event for a conversation
- **THEN** no participant receives it

### Requirement: Connection health and recovery
The server SHALL send a ping on every socket every 25 seconds and close a socket that sent nothing for longer than the idle timeout. A client SHALL answer pings with pong, reconnect with exponential backoff from 1 to 30 seconds with jitter, and re-fetch its conversations and open thread after every (re)connect. A client too slow to receive SHALL be disconnected rather than delay others.

#### Scenario: Silent client closed
- **WHEN** a socket stops answering pings for longer than the idle timeout
- **THEN** the server closes it, while a socket that answers stays open

#### Scenario: Recovering after a disconnect
- **WHEN** a client reconnects after missing events
- **THEN** it re-fetches over REST and shows the messages sent while it was disconnected
