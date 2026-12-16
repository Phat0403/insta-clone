import { useQueryClient, type QueryClient } from "@tanstack/react-query";
import { useEffect, useSyncExternalStore } from "react";
import { API_BASE_URL, apiFetch, readJson } from "@/api/client";
import { useAuth } from "@/auth/useAuth";
import {
  applyNewMessage,
  conversationsKey,
  markAccepted,
  markPeerRead,
  markViewerRead,
  messagesRootKey,
  unreadKey,
  type Message,
  type RealtimeTicket,
} from "./messagesApi";

/** Server → client events. The socket is a hint; REST stays the source of truth. */
export type RealtimeEvent =
  | { type: "message.created"; conversationId: string; message: Message }
  | { type: "conversation.read"; conversationId: string; readerId: string; messageId: string }
  | { type: "conversation.accepted"; conversationId: string }
  | { type: "typing"; conversationId: string; userId: string }
  | { type: "ping" };

const RECONNECT_MIN_MS = 1_000;
const RECONNECT_MAX_MS = 30_000;
/** The server pings every 25 s; this long without any frame means the connection is dead. */
const SILENCE_LIMIT_MS = 60_000;
const TYPING_DISPLAY_MS = 5_000;

/** The API origin with its scheme switched to WebSocket (http → ws, https → wss). */
const WEBSOCKET_BASE_URL = API_BASE_URL.replace(/^http/, "ws");

/**
 * Delay before reconnect attempt `attempt` (0-based): doubling from 1-2 s up to 15-30 s, with the
 * random half spreading the reconnects of many tabs after a server restart.
 */
function reconnectDelay(attempt: number): number {
  const ceiling = Math.min(RECONNECT_MAX_MS, RECONNECT_MIN_MS * 2 ** (attempt + 1));
  return ceiling / 2 + (Math.random() * ceiling) / 2;
}

// ---------------------------------------------------------------------------------------------
// Typing indicators: ephemeral, never in the query cache.

const typingTimers = new Map<string, ReturnType<typeof setTimeout>>();
const typingListeners = new Set<() => void>();

function notifyTyping() {
  typingListeners.forEach((listener) => listener());
}

function showTyping(conversationId: string) {
  clearTimeout(typingTimers.get(conversationId));
  typingTimers.set(
    conversationId,
    setTimeout(() => {
      typingTimers.delete(conversationId);
      notifyTyping();
    }, TYPING_DISPLAY_MS),
  );
  notifyTyping();
}

function hideTyping(conversationId: string) {
  if (typingTimers.has(conversationId)) {
    clearTimeout(typingTimers.get(conversationId));
    typingTimers.delete(conversationId);
    notifyTyping();
  }
}

function subscribeTyping(listener: () => void) {
  typingListeners.add(listener);
  return () => typingListeners.delete(listener);
}

/** Whether the peer in this conversation is typing (shown for 5 s after their last signal). */
export function usePeerTyping(conversationId: string): boolean {
  return useSyncExternalStore(subscribeTyping, () => typingTimers.has(conversationId));
}

// ---------------------------------------------------------------------------------------------
// Event dispatch into the query cache.

function applyRealtimeEvent(queryClient: QueryClient, viewerId: string, event: RealtimeEvent) {
  switch (event.type) {
    case "message.created": {
      applyNewMessage(queryClient, event.message, viewerId);
      if (event.message.senderId !== viewerId) {
        hideTyping(event.conversationId);
        void queryClient.invalidateQueries({ queryKey: unreadKey });
      }
      return;
    }
    case "conversation.read":
      if (event.readerId === viewerId) {
        markViewerRead(queryClient, event.conversationId, event.messageId);
      } else {
        markPeerRead(queryClient, event.conversationId, event.messageId);
      }
      return;
    case "conversation.accepted":
      markAccepted(queryClient, event.conversationId);
      return;
    case "typing":
      if (event.userId !== viewerId) {
        showTyping(event.conversationId);
      }
      return;
    case "ping":
      return;
  }
}

/** After (re)connecting, whatever arrived while disconnected is fetched again. */
function catchUp(queryClient: QueryClient) {
  void queryClient.invalidateQueries({ queryKey: conversationsKey });
  void queryClient.invalidateQueries({ queryKey: messagesRootKey });
  void queryClient.invalidateQueries({ queryKey: unreadKey });
}

// ---------------------------------------------------------------------------------------------
// The connection.

async function fetchTicket(): Promise<string> {
  const response = await apiFetch("/api/v1/realtime/ticket", { method: "POST" });
  return (await readJson<RealtimeTicket>(response)).ticket;
}

/**
 * One WebSocket for the tab: authenticates with a single-use ticket (never the access token in the
 * URL), answers pings, and reconnects with backoff after any close. While the browser is offline it
 * stops trying and reconnects when it comes back online.
 */
class RealtimeConnection {
  private socket: WebSocket | null = null;
  private attempt = 0;
  private reconnectTimer: ReturnType<typeof setTimeout> | undefined;
  private silenceTimer: ReturnType<typeof setTimeout> | undefined;
  private connecting = false;
  private stopped = false;

  constructor(
    private readonly onOpen: () => void,
    private readonly onEvent: (event: RealtimeEvent) => void,
  ) {}

  start() {
    window.addEventListener("online", this.onOnline);
    window.addEventListener("offline", this.onOffline);
    void this.connect();
  }

  stop() {
    this.stopped = true;
    window.removeEventListener("online", this.onOnline);
    window.removeEventListener("offline", this.onOffline);
    clearTimeout(this.reconnectTimer);
    clearTimeout(this.silenceTimer);
    const socket = this.socket;
    this.socket = null;
    socket?.close(1000);
  }

  send(frame: { type: string; conversationId?: string }) {
    if (this.socket?.readyState === WebSocket.OPEN) {
      this.socket.send(JSON.stringify(frame));
    }
  }

  private async connect() {
    if (this.stopped || this.connecting || this.socket || !navigator.onLine) {
      return;
    }
    this.connecting = true;
    let ticket: string;
    try {
      ticket = await fetchTicket();
    } catch {
      this.connecting = false;
      this.scheduleReconnect();
      return;
    }
    this.connecting = false;
    if (this.stopped) {
      return;
    }
    const socket = new WebSocket(
      `${WEBSOCKET_BASE_URL}/api/v1/realtime?ticket=${encodeURIComponent(ticket)}`,
    );
    this.socket = socket;
    socket.onopen = () => {
      this.attempt = 0;
      this.watchSilence(socket);
      this.onOpen();
    };
    socket.onmessage = (message: MessageEvent) => {
      this.watchSilence(socket);
      let event: RealtimeEvent;
      try {
        event = JSON.parse(String(message.data)) as RealtimeEvent;
      } catch {
        return;
      }
      if (event.type === "ping") {
        socket.send(JSON.stringify({ type: "pong" }));
        return;
      }
      this.onEvent(event);
    };
    socket.onclose = () => {
      if (this.socket !== socket) {
        return;
      }
      this.socket = null;
      clearTimeout(this.silenceTimer);
      this.scheduleReconnect();
    };
  }

  private watchSilence(socket: WebSocket) {
    clearTimeout(this.silenceTimer);
    this.silenceTimer = setTimeout(() => socket.close(), SILENCE_LIMIT_MS);
  }

  private scheduleReconnect() {
    clearTimeout(this.reconnectTimer);
    if (this.stopped || !navigator.onLine) {
      return;
    }
    this.reconnectTimer = setTimeout(() => void this.connect(), reconnectDelay(this.attempt));
    this.attempt += 1;
  }

  private readonly onOnline = () => {
    clearTimeout(this.reconnectTimer);
    this.attempt = 0;
    void this.connect();
  };

  private readonly onOffline = () => {
    clearTimeout(this.reconnectTimer);
  };
}

let activeConnection: RealtimeConnection | null = null;

/** Tells the peer the viewer is typing (callers throttle). Dropped while disconnected. */
export function sendTyping(conversationId: string) {
  activeConnection?.send({ type: "typing", conversationId });
}

/** Keeps the tab's realtime connection open while signed in; closes it on sign-out. */
export function useRealtime() {
  const queryClient = useQueryClient();
  const { state } = useAuth();
  const viewerId = state.user?.id;

  useEffect(() => {
    if (!viewerId) {
      return;
    }
    const connection = new RealtimeConnection(
      () => catchUp(queryClient),
      (event) => applyRealtimeEvent(queryClient, viewerId, event),
    );
    activeConnection = connection;
    connection.start();
    return () => {
      connection.stop();
      if (activeConnection === connection) {
        activeConnection = null;
      }
      typingTimers.forEach((timer) => clearTimeout(timer));
      typingTimers.clear();
      notifyTyping();
    };
  }, [queryClient, viewerId]);
}
