import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { clearSession } from "@/auth/session";
import { json } from "@/test/fakeApi";
import { FakeWebSocket } from "@/test/fakeWebSocket";
import { renderApp } from "@/test/renderApp";
import {
  ANA,
  BOB,
  acceptSocket,
  conversation,
  dmServer,
  message,
  requestsTo,
} from "./dmTestServer";

const thread = () => screen.findByRole("log", { name: "Messages with bob" });
const chats = () => screen.findByRole("list", { name: "Chats" });

describe("direct messages", () => {
  beforeEach(() => FakeWebSocket.install());
  afterEach(() => {
    vi.useRealTimers();
    clearSession();
  });

  it("lists the inbox with previews and counts requests on their tab", async () => {
    dmServer({
      conversations: [
        conversation("500", "bob", {
          lastMessage: message("101", { text: "see you" }),
          unreadCount: 1,
        }),
        conversation("501", "carol", {
          lastMessage: message("90", { conversationId: "501", senderId: ANA, text: "thanks" }),
        }),
        conversation("502", "dave", {
          folder: "REQUESTS",
          lastMessage: message("95", { conversationId: "502", senderId: "4", text: "hey!" }),
          unreadCount: 1,
        }),
      ],
      unread: { inbox: 1, requests: 1 },
    });
    renderApp("/direct/inbox");

    const rows = within(await chats()).getAllByRole("link");
    expect(rows.map((row) => row.getAttribute("href"))).toEqual(["/direct/t/500", "/direct/t/501"]);
    expect(rows[0]).toHaveTextContent("Bob");
    expect(rows[0]).toHaveTextContent("see you");
    expect(rows[0]).toHaveTextContent("Unread");
    expect(rows[1]).toHaveTextContent("You: thanks");
    expect(screen.getByRole("heading", { name: "Your messages" })).toBeInTheDocument();

    await userEvent.click(await screen.findByRole("link", { name: "Requests (1)" }));

    const requests = await screen.findByRole("list", { name: "Message requests" });
    expect(within(requests).getByRole("link")).toHaveTextContent("hey!");
    expect(screen.getByRole("link", { name: "Requests (1)" })).toHaveAttribute(
      "aria-current",
      "page",
    );
  });

  it("shows a sent message at once, then the server's copy, never twice", async () => {
    const response = Promise.withResolvers<Response>();
    const { state, fetchMock } = dmServer({
      conversations: [conversation("500", "bob", { lastMessage: message("100") })],
      threads: { "500": [message("100")] },
      extra: {
        "POST /api/v1/conversations/500/messages": () => response.promise,
      },
    });
    renderApp("/direct/t/500");
    const socket = await acceptSocket();
    const box = await screen.findByRole("textbox", { name: "Message" });

    await userEvent.type(box, "hi there{Enter}");

    const log = within(await thread());
    expect(log.getByText("hi there")).toBeInTheDocument();
    expect(log.getByText("Sending…")).toBeInTheDocument();
    expect(box).toHaveValue("");
    expect(socket.sent).toContainEqual({ type: "typing", conversationId: "500" });

    const [request] = requestsTo(fetchMock, "POST", "/api/v1/conversations/500/messages");
    const body = request?.body as { clientMessageId: string; text: string };
    expect(body.text).toBe("hi there");
    const sent = message("101", {
      senderId: ANA,
      clientMessageId: body.clientMessageId,
      text: "hi there",
      createdAt: new Date().toISOString(),
    });
    state.threads["500"]!.unshift(sent);
    // The socket event for this tab's own message may arrive before the response.
    socket.receive({ type: "message.created", conversationId: "500", message: sent });
    await act(async () => response.resolve(json(201, sent)));

    await waitFor(() => expect(log.queryByText("Sending…")).not.toBeInTheDocument());
    expect(log.getAllByText("hi there")).toHaveLength(1);
    expect(within(await chats()).getByRole("link")).toHaveTextContent("You: hi there");
  });

  it("retries a failed send with the same client message id", async () => {
    let failNext = true;
    const { fetchMock } = dmServer({
      conversations: [conversation("500", "bob")],
      threads: { "500": [] },
    });
    const send = fetchMock.getMockImplementation()!;
    fetchMock.mockImplementation(async (input, init) => {
      if (init?.method === "POST" && String(input).endsWith("/conversations/500/messages")) {
        if (failNext) {
          failNext = false;
          return json(500, { title: "Internal Server Error", status: 500 });
        }
      }
      return send(input, init);
    });
    renderApp("/direct/t/500");

    await userEvent.type(await screen.findByRole("textbox", { name: "Message" }), "hello{Enter}");
    const log = within(await thread());
    await userEvent.click(await log.findByRole("button", { name: "Retry" }));

    await waitFor(() => expect(log.queryByText("Not sent.")).not.toBeInTheDocument());
    await waitFor(() => expect(log.queryByText("Sending…")).not.toBeInTheDocument());
    expect(log.getAllByText("hello")).toHaveLength(1);
    const attempts = requestsTo(fetchMock, "POST", "/api/v1/conversations/500/messages").map(
      ({ body }) => body as { clientMessageId: string; text: string },
    );
    expect(attempts).toHaveLength(2);
    expect(attempts[1]).toEqual(attempts[0]);
    expect(attempts[0]!.clientMessageId).toMatch(/^[0-9a-f-]{36}$/);
  });

  it("appends an incoming message to the open thread, moves its chat to the top and reads it", async () => {
    const { fetchMock } = dmServer({
      conversations: [
        conversation("501", "carol", {
          lastMessage: message("120", { conversationId: "501", text: "from carol" }),
        }),
        conversation("500", "bob", { lastMessage: message("100", { text: "earlier" }) }),
      ],
      threads: { "500": [message("100", { text: "earlier" })] },
    });
    renderApp("/direct/t/500");
    const socket = await acceptSocket();
    const log = within(await thread());
    await log.findByText("earlier");

    socket.receive({ type: "typing", conversationId: "500", userId: BOB });
    expect(screen.getByRole("status", { name: "bob is typing" })).toBeInTheDocument();

    socket.receive({
      type: "message.created",
      conversationId: "500",
      message: message("130", { text: "just now", createdAt: new Date().toISOString() }),
    });

    expect(await log.findByText("just now")).toBeInTheDocument();
    expect(screen.queryByRole("status", { name: "bob is typing" })).not.toBeInTheDocument();
    const rows = within(await chats()).getAllByRole("link");
    expect(rows[0]).toHaveAttribute("href", "/direct/t/500");
    expect(rows[0]).toHaveTextContent("just now");
    await waitFor(() =>
      expect(requestsTo(fetchMock, "POST", "/api/v1/conversations/500/read")).toEqual([
        expect.objectContaining({ body: { messageId: "130" } }),
      ]),
    );
  });

  it("shows Seen under my last message once the peer has read it", async () => {
    const mine = message("101", { senderId: ANA, text: "did you see it?" });
    dmServer({
      conversations: [
        conversation("500", "bob", { lastMessage: mine, peerLastReadMessageId: "100" }),
      ],
      threads: { "500": [mine, message("100")] },
    });
    const { queryClient } = renderApp("/direct/t/500");
    const socket = await acceptSocket();
    const log = within(await thread());
    await log.findByText("did you see it?");
    expect(log.queryByText("Seen")).not.toBeInTheDocument();
    // Let the catch-up after connecting finish, so only the event can change the receipt.
    await waitFor(() => expect(queryClient.isFetching()).toBe(0));

    socket.receive({
      type: "conversation.read",
      conversationId: "500",
      readerId: BOB,
      messageId: "101",
    });

    expect(await log.findByText("Seen")).toBeInTheDocument();
  });

  it("answers pings, hides typing after 5 s and catches up after reconnecting", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const { fetchMock } = dmServer({
      conversations: [conversation("500", "bob")],
      threads: { "500": [] },
    });
    renderApp("/direct/t/500");
    const socket = await acceptSocket();
    expect(socket.url).toMatch(/^ws.*\/api\/v1\/realtime\?ticket=t1$/);
    await thread();

    socket.receive({ type: "ping" });
    expect(socket.sent).toContainEqual({ type: "pong" });

    socket.receive({ type: "typing", conversationId: "500", userId: BOB });
    expect(screen.getByRole("status", { name: "bob is typing" })).toBeInTheDocument();
    await act(() => vi.advanceTimersByTimeAsync(5_000));
    expect(screen.queryByRole("status", { name: "bob is typing" })).not.toBeInTheDocument();

    await waitFor(() =>
      expect(requestsTo(fetchMock, "GET", "/api/v1/conversations/500/messages").length).toBe(2),
    );
    const listFetches = () => requestsTo(fetchMock, "GET", "/api/v1/conversations").length;
    const threadFetches = () =>
      requestsTo(fetchMock, "GET", "/api/v1/conversations/500/messages").length;
    const before = { lists: listFetches(), thread: threadFetches() };

    socket.drop();
    await act(() => vi.advanceTimersByTimeAsync(2_000));
    await acceptSocket(2);

    await waitFor(() => expect(threadFetches()).toBe(before.thread + 1));
    expect(listFetches()).toBeGreaterThan(before.lists);
    expect(requestsTo(fetchMock, "POST", "/api/v1/realtime/ticket")).toHaveLength(2);
  });

  it("accepts a request from its banner and moves it to the inbox", async () => {
    let accepted = false;
    const request = conversation("500", "bob", {
      folder: "REQUESTS",
      lastMessage: message("100", { text: "hi ana" }),
      unreadCount: 1,
    });
    const { fetchMock } = dmServer({
      conversations: [request],
      threads: { "500": [message("100", { text: "hi ana" })] },
      unread: { inbox: 0, requests: 1 },
      extra: {
        "POST /api/v1/conversations/500/accept": () => {
          accepted = true;
          request.folder = "INBOX";
          return new Response(null, { status: 204 });
        },
      },
    });
    renderApp("/direct/requests");

    await userEvent.click(
      within(await screen.findByRole("list", { name: "Message requests" })).getByRole("link"),
    );
    expect(await screen.findByText("Bob wants to send you a message")).toBeInTheDocument();
    await within(await thread()).findByText("hi ana");
    // Nothing is marked read while it is still a request.
    expect(requestsTo(fetchMock, "POST", "/api/v1/conversations/500/read")).toHaveLength(0);

    await userEvent.click(screen.getByRole("button", { name: "Accept" }));

    await waitFor(() =>
      expect(screen.queryByText("Bob wants to send you a message")).not.toBeInTheDocument(),
    );
    expect(accepted).toBe(true);
    await waitFor(() =>
      expect(requestsTo(fetchMock, "POST", "/api/v1/conversations/500/read")).toHaveLength(1),
    );
    await userEvent.click(screen.getByRole("link", { name: "Primary" }));
    expect(within(await chats()).getByRole("link")).toHaveAttribute("href", "/direct/t/500");
  });

  it("shows shared posts as cards and deleted ones as unavailable", async () => {
    dmServer({
      conversations: [conversation("500", "bob")],
      threads: {
        "500": [
          message("102", { kind: "POST_SHARE", text: null, post: null }),
          message("101", {
            kind: "POST_SHARE",
            text: null,
            post: {
              id: "7",
              author: { id: "3", username: "carol", displayName: null, avatarUrl: null },
              thumbnailUrl: "http://img.test/thumb7",
              caption: "sunset",
            },
          }),
        ],
      },
    });
    renderApp("/direct/t/500");

    const log = within(await thread());
    const card = await log.findByRole("link", { name: /Shared post by carol/ });
    expect(card).toHaveAttribute("href", "/p/7");
    expect(card).toHaveTextContent("sunset");
    expect(log.getByText("Post unavailable")).toBeInTheDocument();
  });
});
