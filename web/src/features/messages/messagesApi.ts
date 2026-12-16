import {
  useInfiniteQuery,
  useMutation,
  useQuery,
  useQueryClient,
  type InfiniteData,
  type QueryClient,
} from "@tanstack/react-query";
import { apiFetch, jsonBody, readJson, toApiError } from "@/api/client";
import { useAuth } from "@/auth/useAuth";
import type { components } from "@/api/schema";

export type Conversation = components["schemas"]["Conversation"];
export type ConversationFolder = Conversation["folder"];
export type ConversationPage = components["schemas"]["ConversationPage"];
export type Message = components["schemas"]["Message"];
export type MessagePage = components["schemas"]["MessagePage"];
export type SharedPost = components["schemas"]["SharedPost"];
export type UserSummary = components["schemas"]["UserSummary"];
type SendMessageRequest = components["schemas"]["SendMessageRequest"];
type UnreadCounts = components["schemas"]["UnreadCounts"];
export type RealtimeTicket = components["schemas"]["RealtimeTicket"];

export const MAX_MESSAGE_LENGTH = 1_000;

export const conversationsKey = ["conversations"] as const;
export const conversationListsKey = ["conversations", "list"] as const;
export const conversationListKey = (folder: ConversationFolder) =>
  ["conversations", "list", folder] as const;
export const conversationKey = (id: string) => ["conversations", "detail", id] as const;
export const messagesRootKey = ["messages"] as const;
export const messagesKey = (conversationId: string) => ["messages", conversationId] as const;
export const outboxKey = (conversationId: string) => ["outbox", conversationId] as const;
export const unreadKey = ["unread"] as const;

/** Where a folder's list lives. */
export const folderPath = (folder: ConversationFolder) =>
  folder === "REQUESTS" ? "/direct/requests" : "/direct/inbox";

type ConversationData = InfiniteData<ConversationPage, string | null>;
type MessageData = InfiniteData<MessagePage, string | null>;

/**
 * Orders two ids. Ids are time-sortable 64-bit numbers sent as decimal strings without leading
 * zeros, so a longer string is a larger number and equal lengths compare as text.
 */
export function compareIds(a: string, b: string): number {
  if (a.length !== b.length) {
    return a.length - b.length;
  }
  return a < b ? -1 : a > b ? 1 : 0;
}

/** Length as the server counts it (code points), so an emoji counts as one character. */
export function messageLength(text: string): number {
  return [...text.trim()].length;
}

const conversationPath = (id: string) => `/api/v1/conversations/${encodeURIComponent(id)}`;

async function expectNoContent(response: Response) {
  if (!response.ok) {
    throw await toApiError(response);
  }
}

async function startConversation(username: string): Promise<Conversation> {
  return readJson<Conversation>(await apiFetch("/api/v1/conversations", jsonBody({ username })));
}

async function postMessage(conversationId: string, body: SendMessageRequest): Promise<Message> {
  return readJson<Message>(
    await apiFetch(`${conversationPath(conversationId)}/messages`, jsonBody(body)),
  );
}

// ---------------------------------------------------------------------------------------------
// Cache updates shared by the mutations below and the realtime client.

/** Applies `update` to a conversation wherever it is cached: its own entry and both folder lists. */
function updateConversation(
  queryClient: QueryClient,
  id: string,
  update: (conversation: Conversation) => Conversation,
) {
  queryClient.setQueryData<Conversation>(conversationKey(id), (conversation) =>
    conversation ? update(conversation) : conversation,
  );
  queryClient.setQueriesData<ConversationData>(
    { queryKey: conversationListsKey },
    (data) =>
      data && {
        ...data,
        pages: data.pages.map((page) => ({
          ...page,
          items: page.items.map((item) => (item.id === id ? update(item) : item)),
        })),
      },
  );
}

/** The conversation as currently cached, from its own entry or either folder list. */
function findConversation(queryClient: QueryClient, id: string): Conversation | undefined {
  const own = queryClient.getQueryData<Conversation>(conversationKey(id));
  if (own) {
    return own;
  }
  for (const [, data] of queryClient.getQueriesData<ConversationData>({
    queryKey: conversationListsKey,
  })) {
    const found = data?.pages.flatMap((page) => page.items).find((item) => item.id === id);
    if (found) {
      return found;
    }
  }
  return undefined;
}

/**
 * Puts a message into its thread's cache: replaces the copy with the same id, or the same sender's
 * copy with the same client id; otherwise it becomes the newest message. A thread that was never
 * loaded is left alone (it loads in full when opened).
 */
function upsertMessage(queryClient: QueryClient, message: Message) {
  queryClient.setQueryData<MessageData>(messagesKey(message.conversationId), (data) => {
    if (!data) {
      return data;
    }
    const same = (item: Message) =>
      item.id === message.id ||
      (item.senderId === message.senderId && item.clientMessageId === message.clientMessageId);
    if (data.pages.some((page) => page.items.some(same))) {
      return {
        ...data,
        pages: data.pages.map((page) => ({
          ...page,
          items: page.items.map((item) => (same(item) ? message : item)),
        })),
      };
    }
    const [first, ...rest] = data.pages;
    return {
      ...data,
      pages: [{ ...first!, items: [message, ...first!.items] }, ...rest],
    };
  });
}

/**
 * A new message in a conversation: it becomes the last message, a peer's message counts as unread
 * and the conversation moves to the top of its folder. A conversation not in any loaded list
 * (a new one) makes the lists reload.
 */
function bumpConversation(queryClient: QueryClient, message: Message, viewerId: string) {
  const fromPeer = message.senderId !== viewerId;
  const update = (conversation: Conversation): Conversation =>
    conversation.lastMessage && compareIds(conversation.lastMessage.id, message.id) >= 0
      ? conversation
      : {
          ...conversation,
          lastMessage: message,
          updatedAt: message.createdAt,
          unreadCount: conversation.unreadCount + (fromPeer ? 1 : 0),
        };

  queryClient.setQueryData<Conversation>(conversationKey(message.conversationId), (conversation) =>
    conversation ? update(conversation) : conversation,
  );
  let listed = false;
  for (const [key, data] of queryClient.getQueriesData<ConversationData>({
    queryKey: conversationListsKey,
  })) {
    const current = data?.pages
      .flatMap((page) => page.items)
      .find((item) => item.id === message.conversationId);
    if (!data || !current) {
      continue;
    }
    listed = true;
    const pages = data.pages.map((page) => ({
      ...page,
      items: page.items.filter((item) => item.id !== message.conversationId),
    }));
    pages[0] = { ...pages[0]!, items: [update(current), ...pages[0]!.items] };
    queryClient.setQueryData<ConversationData>(key, { ...data, pages });
  }
  if (!listed) {
    void queryClient.invalidateQueries({ queryKey: conversationListsKey });
  }
}

/** A sent message (this tab's or another's): into the thread, and the conversation to the top. */
export function applyNewMessage(queryClient: QueryClient, message: Message, viewerId: string) {
  upsertMessage(queryClient, message);
  bumpConversation(queryClient, message, viewerId);
}

/**
 * A request was accepted: the conversation moves from Requests to the inbox. Its own entry is
 * fetched again, since read receipts hidden while it was a request become visible.
 */
export function markAccepted(queryClient: QueryClient, id: string) {
  const current = findConversation(queryClient, id);
  updateConversation(queryClient, id, (conversation) => ({ ...conversation, folder: "INBOX" }));
  queryClient.setQueryData<ConversationData>(
    conversationListKey("REQUESTS"),
    (data) =>
      data && {
        ...data,
        pages: data.pages.map((page) => ({
          ...page,
          items: page.items.filter((item) => item.id !== id),
        })),
      },
  );
  if (current) {
    queryClient.setQueryData<ConversationData>(conversationListKey("INBOX"), (data) => {
      if (!data || data.pages.some((page) => page.items.some((item) => item.id === id))) {
        return data;
      }
      const [first, ...rest] = data.pages;
      return {
        ...data,
        pages: [{ ...first!, items: [{ ...current, folder: "INBOX" }, ...first!.items] }, ...rest],
      };
    });
  }
  void queryClient.invalidateQueries({ queryKey: conversationKey(id) });
  void queryClient.invalidateQueries({ queryKey: conversationListsKey });
  void queryClient.invalidateQueries({ queryKey: unreadKey });
}

/** The peer read up to `messageId`; receipts never move backwards. */
export function markPeerRead(queryClient: QueryClient, id: string, messageId: string) {
  updateConversation(queryClient, id, (conversation) =>
    conversation.peerLastReadMessageId &&
    compareIds(conversation.peerLastReadMessageId, messageId) >= 0
      ? conversation
      : { ...conversation, peerLastReadMessageId: messageId },
  );
}

/** The viewer read up to `messageId` (here or in another tab): nothing up to it is unread. */
export function markViewerRead(queryClient: QueryClient, id: string, messageId: string) {
  updateConversation(queryClient, id, (conversation) =>
    conversation.lastMessage && compareIds(conversation.lastMessage.id, messageId) > 0
      ? conversation
      : { ...conversation, unreadCount: 0 },
  );
  void queryClient.invalidateQueries({ queryKey: unreadKey });
}

// ---------------------------------------------------------------------------------------------
// Queries

/** One folder's conversations, most recent activity first. */
export function useConversations(folder: ConversationFolder) {
  return useInfiniteQuery({
    queryKey: conversationListKey(folder),
    queryFn: async ({ pageParam }) => {
      const params = new URLSearchParams({ folder: folder.toLowerCase() });
      if (pageParam) {
        params.set("cursor", pageParam);
      }
      return readJson<ConversationPage>(await apiFetch(`/api/v1/conversations?${params}`));
    },
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
  });
}

/** One conversation; shown at once from a loaded list while its own copy loads. */
export function useConversation(id: string) {
  const queryClient = useQueryClient();
  return useQuery({
    queryKey: conversationKey(id),
    queryFn: async () => readJson<Conversation>(await apiFetch(conversationPath(id))),
    placeholderData: () => findConversation(queryClient, id),
    retry: (failureCount, error) =>
      !("status" in error && error.status === 404) && failureCount < 1,
  });
}

/** A thread's messages, pages newest first (the thread reverses them to show the oldest on top). */
export function useMessages(conversationId: string) {
  return useInfiniteQuery({
    queryKey: messagesKey(conversationId),
    queryFn: async ({ pageParam }) => {
      const query = pageParam ? `?before=${encodeURIComponent(pageParam)}` : "";
      return readJson<MessagePage>(
        await apiFetch(`${conversationPath(conversationId)}/messages${query}`),
      );
    },
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
  });
}

/** Conversations with unread messages per folder; the inbox number is the nav badge. */
export function useUnreadCounts() {
  return useQuery({
    queryKey: unreadKey,
    queryFn: async () => readJson<UnreadCounts>(await apiFetch("/api/v1/me/unread")),
  });
}

// ---------------------------------------------------------------------------------------------
// Mutations

/** Opens (or creates) the conversation with `username`. */
export function useStartConversation() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: startConversation,
    onSuccess: (conversation) => {
      queryClient.setQueryData(conversationKey(conversation.id), conversation);
      void queryClient.invalidateQueries({ queryKey: conversationListsKey });
    },
  });
}

/** A message this tab is sending; it shows in the thread until the server's copy replaces it. */
export interface OutgoingMessage {
  clientMessageId: string;
  text: string;
  status: "sending" | "failed";
  createdAt: string;
}

function setOutbox(
  queryClient: QueryClient,
  conversationId: string,
  update: (outbox: OutgoingMessage[]) => OutgoingMessage[],
) {
  queryClient.setQueryData<OutgoingMessage[]>(outboxKey(conversationId), (outbox) =>
    update(outbox ?? []),
  );
}

/** This tab's unconfirmed messages for a thread (kept apart so refetches cannot drop them). */
export function useOutbox(conversationId: string) {
  return useQuery({
    queryKey: outboxKey(conversationId),
    queryFn: () => [] as OutgoingMessage[],
    initialData: [] as OutgoingMessage[],
    staleTime: Infinity,
    gcTime: Infinity,
  }).data;
}

/**
 * Sends text messages. Each shows at once; on success the server's copy replaces it, on failure it
 * stays marked as not sent and `retry` sends it again with the same client id, so a request that
 * reached the server is not stored twice. Replying to a request accepts it.
 */
export function useSendMessage(conversationId: string) {
  const queryClient = useQueryClient();
  const { state } = useAuth();
  const viewerId = state.user?.id ?? "";
  const mutation = useMutation({
    mutationFn: (outgoing: OutgoingMessage) =>
      postMessage(conversationId, {
        clientMessageId: outgoing.clientMessageId,
        text: outgoing.text,
      }),
    onMutate: (outgoing) =>
      setOutbox(queryClient, conversationId, (outbox) =>
        outbox.some((item) => item.clientMessageId === outgoing.clientMessageId)
          ? outbox.map((item) =>
              item.clientMessageId === outgoing.clientMessageId ? outgoing : item,
            )
          : [...outbox, outgoing],
      ),
    onSuccess: (message, outgoing) => {
      const wasRequest = findConversation(queryClient, conversationId)?.folder === "REQUESTS";
      applyNewMessage(queryClient, message, viewerId);
      setOutbox(queryClient, conversationId, (outbox) =>
        outbox.filter((item) => item.clientMessageId !== outgoing.clientMessageId),
      );
      if (wasRequest) {
        markAccepted(queryClient, conversationId);
      }
    },
    onError: (_error, outgoing) =>
      setOutbox(queryClient, conversationId, (outbox) =>
        outbox.map((item) =>
          item.clientMessageId === outgoing.clientMessageId ? { ...item, status: "failed" } : item,
        ),
      ),
  });
  return {
    send: (text: string) =>
      mutation.mutate({
        clientMessageId: crypto.randomUUID(),
        text,
        status: "sending",
        createdAt: new Date().toISOString(),
      }),
    retry: (outgoing: OutgoingMessage) => mutation.mutate({ ...outgoing, status: "sending" }),
  };
}

/** Accepts a message request (recipient only; accepting twice is harmless). */
export function useAcceptConversation(id: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async () =>
      expectNoContent(await apiFetch(`${conversationPath(id)}/accept`, { method: "POST" })),
    onSuccess: () => markAccepted(queryClient, id),
  });
}

/** Marks the thread read up to a message. */
export function useMarkRead(id: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (messageId: string) =>
      expectNoContent(await apiFetch(`${conversationPath(id)}/read`, jsonBody({ messageId }))),
    onSuccess: (_result, messageId) => markViewerRead(queryClient, id, messageId),
  });
}

/**
 * Shares a post with one person: their existing conversation, or a new one by username. The client
 * id is kept across attempts until one succeeds, so retrying after a lost response cannot send it
 * twice.
 */
export function useSharePost(postId: string) {
  const queryClient = useQueryClient();
  const { state } = useAuth();
  const viewerId = state.user?.id ?? "";
  return useMutation({
    mutationFn: async ({
      recipient,
      clientMessageId,
    }: {
      recipient: { conversationId: string | null; username: string };
      clientMessageId: string;
    }) => {
      const conversationId =
        recipient.conversationId ?? (await startConversation(recipient.username)).id;
      return postMessage(conversationId, { clientMessageId, postId });
    },
    onSuccess: (message) => applyNewMessage(queryClient, message, viewerId),
  });
}
