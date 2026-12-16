# Proposal

## Why

Users can follow, like and comment, but have no private way to talk to each other or pass a post along. Direct
messages (issue #66) are the missing social primitive, and they bring the first real-time feature: a message must
appear for the recipient without a reload, on any API instance behind the load balancer.

## What Changes

- 1-to-1 conversations, one per pair of users, opened by username. Anyone can message anyone; when the recipient
  does not follow the sender the conversation waits in the recipient's **Requests** folder until they accept it
  (explicitly or by replying). Requests do not count toward the unread badge.
- Messages: plain text with emoji (1 to 1000 characters, trimmed, line breaks kept) or a shared post, rendered as a
  post card or "Post unavailable" once the post is gone.
- Reliable sending: each message carries a client-generated id; a retried send returns the original message instead
  of a duplicate. Sends are rate limited per user.
- Read receipts (a monotonic read position per participant, shown as "Seen") and per-conversation unread counts plus
  `GET /api/v1/me/unread` for the navigation badge.
- Real time: a WebSocket at `/api/v1/realtime` authenticated by a single-use ticket, delivering new messages, reads,
  accepts and typing indicators; events fan out across API instances through Valkey pub/sub. REST stays the source
  of truth: clients re-fetch after every (re)connect.
- Web: an Instagram-style Direct inbox (Inbox/Requests tabs), thread view with composer, post sharing, unread badge
  in the navigation, live updates and typing indicator.
- Docs: `docs/architecture/messages.md`; the edge proxy routes WebSocket upgrades for the socket path.

## Capabilities

### New Capabilities

- `direct-messages`: conversations between two users, message requests, sending text and shared posts with
  idempotent retries, history, read receipts, unread counts, and real-time delivery over an authenticated socket.

### Modified Capabilities

None.

## Impact

- Database: Flyway `V15__direct_messages.sql` (conversations, conversation_participants, messages).
- API: new endpoints under `/api/v1/conversations`, `/api/v1/me/unread`, `/api/v1/realtime/ticket` and the
  `/api/v1/realtime` WebSocket (permitted without a bearer token; the ticket authenticates it). OpenAPI snapshot and
  `web/src/api/schema.d.ts` regenerated.
- Dependencies: `spring-boot-starter-websocket` in the api module.
- Valkey: ticket keys `rt:ticket:*` (30 s TTL) and pub/sub channels `rt:user:<id>`; a new rate-limit rule
  `message-user` (30 per minute).
- Edge: `deploy/Caddyfile` already proxies `/api/*`, including WebSocket upgrades; Cloudflare proxies WebSockets
  by default.
- Web: new Direct feature, navigation entry with badge, a realtime client with reconnect and backoff.
