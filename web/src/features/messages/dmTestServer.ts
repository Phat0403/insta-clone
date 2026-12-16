import { waitFor } from "@testing-library/react";
import { expect, type Mock } from "vitest";
import { fakeApi, json, profile, session, type Handler } from "@/test/fakeApi";
import { FakeWebSocket } from "@/test/fakeWebSocket";
import type { Conversation, Message } from "./messagesApi";

type Handlers = Record<string, Handler>;

/** The viewer is ana (id 1); her peers are bob (2), carol (3) and dave (4). */
export const ANA = "1";
export const BOB = "2";

const peers: Record<string, Conversation["peer"]> = {
  bob: { id: BOB, username: "bob", displayName: "Bob", avatarUrl: null },
  carol: { id: "3", username: "carol", displayName: null, avatarUrl: null },
  dave: { id: "4", username: "dave", displayName: null, avatarUrl: null },
};

export function message(id: string, overrides: Partial<Message> = {}): Message {
  return {
    id,
    conversationId: "500",
    senderId: BOB,
    clientMessageId: `client-${id}`,
    kind: "TEXT",
    text: `text ${id}`,
    post: null,
    createdAt: new Date(Date.now() - 60_000).toISOString(),
    ...overrides,
  };
}

export function conversation(
  id: string,
  peer: keyof typeof peers,
  overrides: Partial<Conversation> = {},
): Conversation {
  return {
    id,
    peer: peers[peer]!,
    folder: "INBOX",
    lastMessage: null,
    unreadCount: 0,
    peerLastReadMessageId: null,
    updatedAt: new Date(Date.now() - 60_000).toISOString(),
    ...overrides,
  };
}

const page = <T>(items: T[]) => ({ items, nextCursor: null });

/**
 * A small in-memory DM backend for ana: conversation lists by folder, threads (newest first),
 * sending (idempotent on the client id), unread counts and realtime tickets. `extra` adds or
 * overrides handlers.
 */
export function dmServer({
  conversations = [],
  threads = {},
  unread = { inbox: 0, requests: 0 },
  extra = {},
}: {
  conversations?: Conversation[];
  threads?: Record<string, Message[]>;
  unread?: { inbox: number; requests: number };
  extra?: Handlers;
} = {}) {
  const state = { conversations, threads, unread, nextId: 900 };
  const find = (id: string) => state.conversations.find((item) => item.id === id);
  const threadId = (url: URL) => url.pathname.split("/")[4]!;

  const handlers: Handlers = {
    "POST /api/v1/auth/refresh": () => json(200, session("ana")),
    "GET /api/v1/users/ana": () => json(200, profile("ana")),
    "GET /api/v1/me/unread": () => json(200, state.unread),
    "POST /api/v1/realtime/ticket": () => json(200, { ticket: "t1", expiresIn: 30 }),
    "GET /api/v1/conversations": (_init, url) => {
      const folder = url.searchParams.get("folder")?.toUpperCase();
      return json(200, page(state.conversations.filter((item) => item.folder === folder)));
    },
  };
  for (const item of state.conversations) {
    const base = `/api/v1/conversations/${item.id}`;
    handlers[`GET ${base}`] = (_init, url) => json(200, find(threadId(url)));
    handlers[`GET ${base}/messages`] = (_init, url) =>
      json(200, page(state.threads[threadId(url)] ?? []));
    handlers[`POST ${base}/read`] = () => new Response(null, { status: 204 });
    handlers[`POST ${base}/messages`] = (init, url) => {
      const id = threadId(url);
      const body = JSON.parse(String(init?.body)) as {
        clientMessageId: string;
        text?: string;
        postId?: string;
      };
      const thread = (state.threads[id] ??= []);
      const existing = thread.find((item) => item.clientMessageId === body.clientMessageId);
      if (existing) {
        return json(200, existing);
      }
      const sent = message(String(state.nextId++), {
        conversationId: id,
        senderId: ANA,
        clientMessageId: body.clientMessageId,
        kind: body.postId ? "POST_SHARE" : "TEXT",
        text: body.text ?? null,
        post: body.postId
          ? {
              id: body.postId,
              author: peers.bob!,
              thumbnailUrl: null,
              caption: null,
            }
          : null,
        createdAt: new Date().toISOString(),
      });
      thread.unshift(sent);
      const current = find(id)!;
      Object.assign(current, { lastMessage: sent, folder: "INBOX" });
      return json(201, sent);
    };
  }
  const fetchMock = fakeApi({ ...handlers, ...extra });
  return { state, fetchMock };
}

/** Requests the app made to `method path`, with their parsed JSON bodies. */
export function requestsTo(
  fetchMock: Mock<typeof fetch>,
  method: string,
  path: string,
): { url: URL; body: unknown }[] {
  return fetchMock.mock.calls
    .filter(([input, init]) => {
      const url = new URL(String(input));
      return (init?.method ?? "GET") === method && url.pathname === path;
    })
    .map(([input, init]) => ({
      url: new URL(String(input)),
      body: init?.body ? JSON.parse(String(init.body)) : undefined,
    }));
}

/** Waits for the app to open its realtime socket, then accepts it. */
export async function acceptSocket(count = 1): Promise<FakeWebSocket> {
  await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(count));
  const socket = FakeWebSocket.latest();
  socket.open();
  return socket;
}
