-- Direct messages (docs/architecture/messages.md). One conversation per pair of users: the pair is
-- stored ordered (user_low_id < user_high_id) under a unique constraint, so concurrent
-- "get or create" requests from either side converge on one row (INSERT ... ON CONFLICT DO NOTHING).
-- Deleting either user deletes the conversation with its participants and messages.
CREATE TABLE conversations (
    id              bigint      PRIMARY KEY,
    user_low_id     bigint      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    user_high_id    bigint      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at      timestamptz NOT NULL,
    -- The newest message (a TSID, so also its time order); null until the first message.
    last_message_id bigint,
    last_message_at timestamptz,
    CONSTRAINT uq_conversations_pair UNIQUE (user_low_id, user_high_id),
    CONSTRAINT ck_conversations_pair_ordered CHECK (user_low_id < user_high_id)
);

CREATE INDEX ix_conversations_user_high ON conversations (user_high_id);

-- Each participant's own view of the conversation: folder, read position, unread counter. The
-- conversation's last_message_id is copied here so one index serves "my inbox, newest first".
-- folder is INBOX exactly when the participant accepted (accepted_at set): by sending, by the
-- explicit accept, or automatically because they follow the other participant.
CREATE TABLE conversation_participants (
    conversation_id      bigint      NOT NULL REFERENCES conversations (id) ON DELETE CASCADE,
    user_id              bigint      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    peer_id              bigint      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    folder               text        NOT NULL,
    accepted_at          timestamptz,
    last_message_id      bigint,
    -- Monotonic: only ever moves to a newer message.
    last_read_message_id bigint,
    -- Messages from the peer newer than last_read_message_id; maintained by send and read.
    unread_count         integer     NOT NULL DEFAULT 0,
    CONSTRAINT pk_conversation_participants PRIMARY KEY (conversation_id, user_id),
    CONSTRAINT ck_conversation_participants_folder CHECK (
        (folder = 'INBOX' AND accepted_at IS NOT NULL) OR (folder = 'REQUESTS' AND accepted_at IS NULL)),
    CONSTRAINT ck_conversation_participants_unread CHECK (unread_count >= 0)
);

-- Conversation lists: one folder of one user, by last activity (empty conversations are not
-- listed). Also serves the user_id foreign key.
CREATE INDEX ix_conversation_participants_list
    ON conversation_participants (user_id, folder, last_message_id DESC);
-- Unread badge: conversations with unread messages per folder.
CREATE INDEX ix_conversation_participants_unread
    ON conversation_participants (user_id, folder)
    WHERE unread_count > 0;
CREATE INDEX ix_conversation_participants_peer ON conversation_participants (peer_id);

-- Messages, newest first by TSID within a conversation. A send is idempotent per sender and
-- client-generated id. A shared post keeps its id without a foreign key: a deleted or unpublished
-- post is shown as unavailable when read. Text rules (1 to 1000 characters after trimming) are
-- checked in code; the CHECK is a safety net.
CREATE TABLE messages (
    id                bigint      PRIMARY KEY,
    conversation_id   bigint      NOT NULL REFERENCES conversations (id) ON DELETE CASCADE,
    sender_id         bigint      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    client_message_id uuid        NOT NULL,
    kind              text        NOT NULL,
    text              text,
    post_id           bigint,
    created_at        timestamptz NOT NULL,
    CONSTRAINT uq_messages_sender_client_id UNIQUE (sender_id, client_message_id),
    CONSTRAINT ck_messages_content CHECK (
        (kind = 'TEXT' AND post_id IS NULL AND char_length(text) BETWEEN 1 AND 1000)
        OR (kind = 'POST_SHARE' AND text IS NULL AND post_id IS NOT NULL))
);

CREATE INDEX ix_messages_conversation ON messages (conversation_id, id DESC);
