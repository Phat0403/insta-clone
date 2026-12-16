# Direct messages

1-to-1 conversations with text and shared posts, message requests, read receipts, unread badges
and real-time delivery to every open tab, on any number of API instances. Planning:
`openspec/changes/add-direct-messages` (capability `direct-messages`).

## Data model

```
conversations                     conversation_participants (one row per side)       messages
-------------                     -------------------------                          --------
id              PK (TSID)         conversation_id, user_id   PK                      id                PK (TSID)
user_low_id  ┐  UNIQUE pair,      peer_id                                            conversation_id
user_high_id ┘  low < high        folder         INBOX | REQUESTS                    sender_id
created_at                        accepted_at    set exactly when INBOX              client_message_id uuid
last_message_id                   last_message_id   (copy, for the list index)       kind   TEXT | POST_SHARE
last_message_at                   last_read_message_id  (monotonic)                  text   (TEXT only)
                                  unread_count   peer messages after the read pos.   post_id (POST_SHARE only, no FK)
                                                                                     created_at
```

| Index | Serves |
|---|---|
| `conversations (user_low_id, user_high_id)` unique | get-or-create, one conversation per pair |
| `conversation_participants (user_id, folder, last_message_id DESC)` | a folder, most recent first (keyset on the last message's TSID) |
| `conversation_participants (user_id, folder) WHERE unread_count > 0` | `GET /me/unread` |
| `messages (conversation_id, id DESC)` | history pages, the unread recount |
| `messages (sender_id, client_message_id)` unique | idempotent send |

Deleting a user cascades their conversations, participant rows and messages. A shared post keeps its
id without a foreign key: if the post is deleted or no longer published, the message stays and its
`post` is `null` ("Post unavailable"). Empty conversations exist (opening one returns its id) but
are not listed.

## Rules

- **Requests.** The opener's side is in the Inbox. The other side is in the Inbox if they follow the
  opener (checked again on every message), otherwise in Requests until they accept
  (`POST /conversations/{id}/accept`, idempotent) or reply. Requests never count toward the
  navigation badge: `GET /me/unread` returns `{inbox, requests}` separately.
- **Read receipts.** `POST /conversations/{id}/read {messageId}` only ever moves the position
  forward. The peer sees it as `peerLastReadMessageId` (the web shows "Seen" under your last message
  once it is read), except while the conversation is still in the reader's Requests.
- **Unread counter.** A send increments the recipient's `unread_count` (only for a message newer
  than their read position) after locking the conversation row; a read locks the reader's row, then
  recounts the peer's messages after the new position. Either the recount sees a concurrent send or
  the send increments after the read, so the counter stays exact without scanning history.
- **Limits.** Text 1 to 1000 characters after trimming (line breaks kept, plain text only); history
  pages 30 by default, at most 100; conversation pages 20, at most 50; 30 new messages per user per
  minute (`app.rate-limit.rules.message-user`), answered with 429 and Retry-After.

## Idempotent sending

Every send carries a `clientMessageId` (UUID) the client generates once per message and reuses on
every retry (timeouts, reconnects, double clicks):

1. Look up `(sender_id, client_message_id)`. Found in this conversation: return it with **200**, no
   rate-limit hit, no event. Found in another conversation: **409**.
2. Otherwise consume the rate limit and `INSERT ... ON CONFLICT (sender_id, client_message_id) DO
   NOTHING RETURNING ...`. Concurrent duplicates serialize on the unique index; the loser reads the
   winner's row and returns 200. The winner returns **201**.

## Real-time delivery

```
 Browser A (tab 1, tab 2)            API instance 1                 Valkey                 API instance 2            Browser B
 ────────────────────────            ──────────────                 ──────                 ──────────────            ─────────
 POST /realtime/ticket  ───────────▶ SET rt:ticket:<t> = A EX 30 ─▶
 WS /api/v1/realtime?ticket=t ─────▶ GETDEL rt:ticket:<t> ────────▶
                                     SUBSCRIBE rt:user:A ─────────▶  (first socket of A here)
                                                                                           POST /conversations/{id}/messages ◀── B
                                                                                           INSERT message; COMMIT
                                                                     ◀──────────────────── PUBLISH rt:user:A {message.created}
                                                                     ◀──────────────────── PUBLISH rt:user:B {message.created}
 ◀── message.created (both tabs) ─── forward to A's sockets ◀─────── rt:user:A
                                                                     rt:user:B ──────────▶ forward to B's sockets ──▶ B's other tabs
```

- **Ticket.** Browsers cannot send an `Authorization` header on a WebSocket handshake and an access
  token in a URL ends up in logs, so the client trades its bearer token for an opaque 256-bit ticket
  (`POST /api/v1/realtime/ticket` → `{ticket, expiresIn: 30}`), valid for one handshake within 30 s
  (`GETDEL`). The handshake path is open in Spring Security; without a valid ticket it is refused
  with 401 (503 if Valkey is unreachable). The `Origin` header must be one of `app.web.allowed-origins`
  (CORS refuses others with 403 before the ticket is touched).
- **Fan-out.** Events are published to `rt:user:<id>` of each recipient after the database
  transaction commits. Each instance subscribes to a user's channel while it holds at least one
  socket of that user and forwards frames verbatim to all of them, so one publish reaches every tab
  on every instance; adding instances adds subscribers, not work for the publisher.
- **Frames** (JSON, `type` first). Server → client: `message.created {conversationId, message}`
  (to both participants, so the sender's other tabs update too), `conversation.read
  {conversationId, readerId, messageId}`, `conversation.accepted {conversationId}`,
  `typing {conversationId, userId}` (peer only, never stored), `ping`. Client → server:
  `typing {conversationId}` (relayed only if the sender is a participant; at most every 3 s from the
  client, extra ones dropped server side), `pong`.
- **REST is the source of truth.** A socket can miss events (between handshake and subscription,
  during a reconnect, after a slow-consumer disconnect). After every (re)connect the client
  re-fetches its conversation list and the open thread; events are hints that trigger cache updates.

## Connection health and limits

| Setting (`app.realtime.*`) | Default | Purpose |
|---|---|---|
| `ticket-ttl` | 30s | ticket lifetime |
| `heartbeat-interval` | 25s | server `ping` to every socket; keeps proxies (Cloudflare closes idle WebSockets after 100 s) from dropping quiet sockets |
| `idle-timeout` | 75s | a socket that sent nothing (not even `pong`) for this long is closed with 4000 |
| `send-buffer-frames` | 256 | frames queued per socket; a client that falls further behind is closed with 1013 instead of slowing others |
| `max-inbound-frame-bytes` | 4096 | larger client frames close the socket (1009) |

Each socket has its own bounded queue drained by its own virtual thread; the pub/sub dispatcher only
enqueues, in publish order. On shutdown every socket is closed with 1001 so clients reconnect to
another instance. The client reconnects with exponential backoff from 1 s to 30 s with jitter and
answers every `ping` with `pong`. Metrics: `realtime.connections` (sockets open on the instance),
`realtime.publish.errors`.

## Edge

`deploy/Caddyfile` routes `/api/*` (which includes `/api/v1/realtime`) through `reverse_proxy`,
which passes WebSocket upgrades through unchanged. Cloudflare proxies WebSockets on all plans by
default. A Caddy config reload or an API rollout closes open sockets; clients reconnect and re-sync.

## Scaling notes

- One Valkey subscription per connected user per instance; Valkey handles very large channel counts.
  Beyond one Valkey node, shard users' channels across nodes (sharded pub/sub).
- Sends cost one insert and three single-row updates in one transaction; the conversation row lock
  serializes only sends within the same conversation.
- Unread badges and conversation lists are index range scans; no query counts message history except
  the read recount, which scans only messages newer than the new read position.
