# Design

## Context

The API is a stateless Spring Boot service (several replicas behind Caddy and Cloudflare) on Postgres and Valkey,
with plain SQL through `JdbcClient`, TSID ids (`IdGenerator`), keyset cursors (`KeysetCursor`), problem+json errors
(`ApiProblem`) and a Valkey fixed-window `RateLimiter`. Nothing pushes data to browsers yet: every screen polls or
re-fetches. See proposal.md for why direct messages are needed; requirements are in
specs/direct-messages/spec.md.

## Goals / Non-Goals

**Goals:**

- Exactly-once message storage under client retries and concurrent duplicates.
- Delivery to every open client of both participants, whichever API instance holds their socket.
- Unread badges that cost O(1) per read, not a scan of message history.
- No change to how the rest of the API authenticates (bearer tokens, no cookies/sessions for the socket).

**Non-Goals:**

- Group conversations, message editing/deletion, attachments other than shared posts, blocking/muting, push
  notifications, end-to-end encryption, delivery ("delivered") receipts.
- Guaranteed socket delivery: the socket is a hint; REST is the source of truth.

## Decisions

### D1. Data model: ordered pair, per-participant rows, messages by TSID

- `conversations(id, user_low_id, user_high_id, created_at, last_message_id, last_message_at)` with
  `UNIQUE (user_low_id, user_high_id)` and `CHECK (user_low_id < user_high_id)`. Get-or-create is
  `INSERT ... ON CONFLICT DO NOTHING RETURNING id`, then a fresh `SELECT` when another transaction won; in READ
  COMMITTED the losing insert waits for the winner's commit, so its participants are visible too.
  *Alternative:* a `(user_a, user_b)` pair in either order with a functional unique index on
  `(least, greatest)` - equivalent, but the ordered columns make the invariant explicit and indexable.
- `conversation_participants(conversation_id, user_id, peer_id, folder, accepted_at, last_message_id,
  last_read_message_id, unread_count)`: each side's view. `last_message_id` is copied from the conversation so the
  index `(user_id, folder, last_message_id DESC)` serves "my inbox, most recent first" without a join sort; the
  keyset cursor is the last message's TSID. A CHECK ties `folder = 'INBOX'` to `accepted_at IS NOT NULL`.
- `messages(id, conversation_id, sender_id, client_message_id uuid, kind, text, post_id, created_at)` with
  `UNIQUE (sender_id, client_message_id)` and index `(conversation_id, id DESC)` for history pages.
- Deleting a user cascades conversations, participants and messages. `post_id` has **no** foreign key: a deleted
  post must not delete or rewrite the message, and `ON DELETE SET NULL` would break the "POST_SHARE has a post"
  CHECK and lose which post it was. Shared posts are resolved at read time (published only, in one query per page)
  and reported as `null` ("Post unavailable") otherwise.

### D2. Unread counts: a per-participant counter kept exact under concurrency

Options: (a) count unread messages per conversation at read time; (b) a counter per participant. (a) is a
`count(*)` per listed conversation (bounded by the page, but repeated on every inbox load and badge poll) and the
badge would need it for *all* conversations. (b) makes the list and badge index-only: the badge is
`count(*) ... WHERE user_id = ? AND unread_count > 0 GROUP BY folder` on a partial index.

The counter is kept exact by lock order: a send inserts the message, then locks the conversation row, then
increments the recipient's counter (only if the message is newer than their read position). A read locks the
reader's participant row first and only then, in a new statement, recounts the peer's messages after the new
position (a bounded range scan of the newest messages). A send that committed before the lock is seen by the
recount; one that commits after increments afterwards; nothing is lost or counted twice. The read position moves
with `GREATEST` semantics only (monotonic), so a stale or reordered read request is a no-op.

### D3. Requests folder

Folder is stored per participant. The opener's side is accepted; the other side is accepted if they follow the
opener. On each send the sender's side is accepted (a reply accepts) and the recipient's side is accepted if the
recipient now follows the sender (a primary-key lookup in `follows`). Accept is an idempotent conditional
`UPDATE ... WHERE folder = 'REQUESTS'`; only a real transition is announced. While the reader's side is still a
request their read position is hidden from the peer (REST returns `peerLastReadMessageId: null`, the
`conversation.read` event goes only to the reader's own sockets), as Instagram does.

### D4. Idempotent send

The client generates a UUID per message and reuses it on retry. The service first looks the pair
`(sender, clientMessageId)` up - a replay returns 200 with the stored message without consuming the rate limit or
publishing again - then inserts with `ON CONFLICT (sender_id, client_message_id) DO NOTHING RETURNING`. Concurrent
duplicates serialize on the unique index; the loser re-reads the winner's row and returns 200. A key reused in a
different conversation is a client bug and gets 409 rather than silently returning a message from elsewhere.

### D5. Realtime transport: raw WebSocket with ticket auth

Spring WebSocket (`@EnableWebSocket`), one handler at `/api/v1/realtime`, JSON text frames with a `type` field.
*Alternatives:* STOMP (broker semantics we don't need, larger client), Server-Sent Events (no client-to-server
channel for typing; one more long-lived HTTP connection per tab anyway), long polling (latency and load).

Browsers cannot set an `Authorization` header on a WebSocket handshake, and an access token in a URL leaks into
proxy/CDN logs. The client exchanges its bearer token for an opaque 256-bit ticket (`POST /realtime/ticket`),
stored in Valkey as `rt:ticket:<ticket> -> userId` with a 30 s TTL and redeemed with `GETDEL` (single use, atomic
across instances). Spring Security permits the handshake path; the handshake interceptor answers 401 without a
valid ticket and 503 when Valkey is unreachable. The Origin header is checked by the existing CORS configuration
(the same allowed web origins; a foreign origin gets 403 before the ticket is touched) and again by the WebSocket
registration's allowed origins.

### D6. Fan-out across instances: Valkey pub/sub per user

Each event is published to `rt:user:<userId>` for each recipient (both participants; typing only to the peer).
Every instance keeps a registry `userId -> sockets` and holds a Valkey subscription for a channel exactly while it
has at least one socket of that user (subscribe on the first, unsubscribe after the last, serialized per user by a
striped lock). Incoming frames are forwarded verbatim, so the publisher serializes once. Publishing happens in an
`afterCommit` transaction synchronization: no event for a rolled-back write, and a client that reacts by
re-fetching always sees the row. Publishing is best effort (logged, `realtime.publish.errors` counted).
*Alternatives:* one global channel (every instance receives every event: O(instances x events)); Valkey Streams
with consumer groups (durable, but persistence is REST's job here); sticky sessions with direct delivery (breaks on
instance loss and still needs cross-instance routing for the other participant).

Ordering: the listener container dispatches on one thread, so a socket receives events in publish order (Valkey
preserves order per connection).

### D7. Slow consumers, heartbeat, limits

Each socket has a bounded queue (`send-buffer-frames`, 256) drained by its own virtual thread; the dispatcher only
enqueues. A full queue closes the socket with 1013 (try again later) instead of blocking the dispatcher or
buffering without bound; the client reconnects and re-syncs. A scheduler pings every socket every 25 s (keeps
Cloudflare's 100 s idle timeout from closing quiet sockets) and closes sockets with no inbound frame for 75 s
(code 4000). Inbound frames are capped at 4 KiB; typing is accepted at most once a second per socket before any
database lookup (clients send it at most every 3 s). On shutdown sockets are closed with 1001 so clients move to
another instance.

### D8. Rate limit

The existing `RateLimiter` with a new rule `message-user` (30 per 60 s per sender), consumed only for new messages
(after the replay lookup), so a client retrying an accepted message is never throttled. Over the limit:
`429 /problems/rate-limited` with Retry-After. The rule fails open like the others if Valkey is down.

### D9. API shape

As in the contract agreed with the web slice; shared post authors reuse the `UserSummary` schema (id, username,
displayName, avatarUrl). Message history pages default to 30 and allow up to 100 (`PageSize.resolve` gained an
overload with custom bounds). Empty conversations are reachable by id but not listed.

## Risks / Trade-offs

- [A message published between handshake and subscription is missed] -> clients re-fetch after every (re)connect;
  tests wait for the subscription before asserting delivery.
- [Valkey down: no realtime events, no new tickets] -> REST keeps working; clients back off and keep retrying; the
  handshake answers 503; publish errors are counted.
- [Clock skew between instances can make a TSID slightly older than the recipient's read position] -> the unread
  increment is skipped for such a message; the next read recount corrects it. `GREATEST` keeps last-message
  ordering monotonic.
- [One subscription per connected user per instance] -> Valkey handles very large numbers of channels; for much
  larger scale shard channels by user id across Valkey nodes.
- [Typing relay costs one participant lookup per event] -> bounded by the per-socket throttle.
- [WebSocket through the edge] -> Caddy's `reverse_proxy` passes Upgrade requests for `/api/*`; Cloudflare proxies
  WebSockets by default. A Caddy config reload closes open sockets; clients reconnect.

## Migration Plan

Additive: Flyway `V15__direct_messages.sql` creates new tables only; the deployment pipeline migrates before
rollout. Rollback: deploy the previous image (it ignores the new tables); the migration does not need reverting.
