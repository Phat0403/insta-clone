# Tasks

## 1. Data model

- [x] 1.1 Add Flyway `V15__direct_messages.sql` (conversations with the ordered unique pair, conversation_participants with folder/accepted_at/read position/unread counter, messages with `UNIQUE (sender_id, client_message_id)` and `(conversation_id, id DESC)`, user cascades, shared post id without FK) per design D1; verify `MigrateModeIT` and `ApplicationStartsIT` pass (Hibernate validate on the migrated schema).

## 2. Conversations and messages API

- [x] 2.1 Implement `POST /api/v1/conversations` get-or-create (`ON CONFLICT DO NOTHING`, 201/200, self 400, unknown 404) and `GET /api/v1/conversations/{id}` (non-participant 404); verify `MessageIT` opens-from-either-side, concurrent-opens (one row, one 201) and cannot-message-yourself tests.
- [x] 2.2 Implement send (`POST /conversations/{id}/messages`: text rules, post share of published posts, exactly one of text/postId, idempotent replay 200, concurrent duplicates, 409 on reuse elsewhere) per design D4; verify `MessageIT` trimmed-text, invalid-messages, repeated-clientMessageId, concurrent-duplicates and share/unavailable-post tests.
- [x] 2.3 Implement the requests rule (opener accepted, follower auto-accept, reply accepts) and `POST /conversations/{id}/accept` per design D3; verify `MessageIT` request/accept, reply-accepts, follower-inbox and follow-later tests.
- [x] 2.4 Implement `GET /conversations?folder=` (last activity desc, keyset, empty conversations hidden) and `GET /conversations/{id}/messages?before=` (30 default, 100 max; `PageSize.resolve` overload); verify `MessageIT` conversation-list and message-paging tests and `PagingTest`.
- [x] 2.5 Implement `POST /conversations/{id}/read` (monotonic, recount under lock) and `GET /me/unread` with the per-participant counter per design D2, hiding read positions of requests; verify `MessageIT` read-position and request-read-privacy tests.
- [x] 2.6 Enforce participant-only access (404) and the `message-user` rate limit (30/min, replays exempt) per design D8; verify `MessageIT` only-participants and rate-limit tests.
- [x] 2.7 Update the OpenAPI snapshot (nullable `$ref` properties as `anyOf [$ref, null]`) and regenerate `web/src/api/schema.d.ts`; verify `OpenApiSnapshotIT` passes and `npm run gen:api` output is committed.

## 3. Realtime

- [x] 3.1 Add `spring-boot-starter-websocket`, the ticket service (`rt:ticket:*`, 30 s, `GETDEL`), `POST /api/v1/realtime/ticket`, the handshake interceptor and the socket registration at `/api/v1/realtime` (permitted in `SecurityConfig`, allowed origins) per design D5; verify `RealtimeIT` ticket, single-use and foreign-origin tests and `RealtimeClusterIT` expired-ticket test.
- [x] 3.2 Add the per-instance registry with per-user Valkey subscriptions, after-commit publishing for message.created / conversation.accepted / conversation.read, and typing relay to participants per design D6; verify `RealtimeIT` delivery-to-every-socket, no-replay-announcement, accept/read-events and typing tests, and `RealtimeClusterIT` cross-instance delivery test.
- [x] 3.3 Add the bounded per-socket send queue, heartbeat ping, idle close, inbound frame limit and shutdown close per design D7; verify `RealtimeClusterIT` ping/idle-close test.
- [x] 3.4 Confirm the edge routes the socket (`deploy/Caddyfile` `/api/*` reverse_proxy, comment added) and document data model, delivery flow, idempotency, scaling and limits in `docs/architecture/messages.md` (linked from README); verify the documented endpoints and settings match `application.yaml` and the OpenAPI snapshot.

## 4. Web

- [x] 4.1 Build the Direct inbox (Primary/Requests tabs, unread badge on the Messages link), thread view (composer, Accept banner, "Seen", typing), Message button on profiles and post sharing, against the generated schema (web slice); verify with the web slice's Vitest suites.
- [x] 4.2 Add the realtime client (ticket, reconnect with 1-30 s jittered backoff, pong, re-fetch after reconnect, typing throttle 3 s / display 5 s) (web slice); verify with the web slice's Vitest suites.
- [x] 4.3 Write the Playwright E2E `web/e2e/messages.spec.ts` (two contexts: request, accept, reply seen live, "Seen", replayed clientMessageId not duplicated).

## 5. Integration check

- [ ] 5.1 Run the full backend and web suites and the Playwright E2E (`npm run e2e -- messages`) against the local compose stack rebuilt with this change; verify all pass (integrator).
- [ ] 5.2 Verify live: two browsers on the demo environment exchange messages through Cloudflare and Caddy without reload (integrator).

## Workflow follow-up

- Archive the change after review (`openspec archive add-direct-messages`) and verify `openspec/specs/direct-messages` exists.
