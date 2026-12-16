import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { clearSession } from "@/auth/session";
import { json, postMedia, profile } from "@/test/fakeApi";
import { FakeWebSocket } from "@/test/fakeWebSocket";
import { renderApp } from "@/test/renderApp";
import { TestIntersectionObserver } from "@/test/testIntersectionObserver";
import { acceptSocket, conversation, dmServer, message, requestsTo } from "./dmTestServer";

const feedPost = {
  id: "7",
  author: { id: "2", username: "bob", displayName: null, avatarUrl: null },
  caption: "sunset",
  media: [postMedia("m7")],
  createdAt: new Date(Date.now() - 3_600_000).toISOString(),
  likeCount: 0,
  likedByMe: false,
  commentCount: 0,
  status: "PUBLISHED",
  failureReason: null,
};

const feed = () => json(200, { items: [feedPost], nextCursor: null });

describe("ways into messages", () => {
  beforeEach(() => {
    FakeWebSocket.install();
    TestIntersectionObserver.install();
  });
  afterEach(() => clearSession());

  it("badges the Messages link with unread chats and keeps the count fresh", async () => {
    const { state } = dmServer({
      unread: { inbox: 3, requests: 5 },
      extra: { "GET /api/v1/feed": feed },
    });
    renderApp("/");
    const nav = within(await screen.findByRole("navigation", { name: "Main" }));
    const link = nav.getByRole("link", { name: "Messages" });

    expect(link).toHaveAttribute("href", "/direct/inbox");
    await waitFor(() => expect(link).toHaveAccessibleDescription("3 unread chats"));
    expect(within(link).getByTestId("messages-badge")).toHaveTextContent("3");

    const socket = await acceptSocket();
    state.unread = { inbox: 4, requests: 5 };
    socket.receive({
      type: "message.created",
      conversationId: "777",
      message: message("300", { conversationId: "777" }),
    });

    await waitFor(() => expect(link).toHaveAccessibleDescription("4 unread chats"));
  });

  it("opens the conversation from a profile's Message button", async () => {
    const { fetchMock } = dmServer({
      conversations: [conversation("500", "bob")],
      threads: { "500": [message("100", { text: "old news" })] },
      extra: {
        "GET /api/v1/users/bob": () => json(200, profile("bob", { id: "2" })),
        "GET /api/v1/users/bob/posts": () => json(200, { items: [], nextCursor: null }),
        "POST /api/v1/conversations": () => json(200, conversation("500", "bob")),
      },
    });
    renderApp("/bob");

    await userEvent.click(await screen.findByRole("button", { name: "Message" }));

    const log = await screen.findByRole("log", { name: "Messages with bob" });
    expect(await within(log).findByText("old news")).toBeInTheDocument();
    expect(requestsTo(fetchMock, "POST", "/api/v1/conversations")).toEqual([
      expect.objectContaining({ body: { username: "bob" } }),
    ]);
  });

  it("shares a post with a recent chat", async () => {
    const { fetchMock } = dmServer({
      conversations: [conversation("501", "carol")],
      threads: { "501": [] },
      extra: { "GET /api/v1/feed": feed },
    });
    renderApp("/");
    const [card] = await screen.findAllByRole("article", { name: "Post by bob" });

    await userEvent.click(within(card!).getByRole("button", { name: "Share" }));
    const dialog = within(await screen.findByRole("dialog", { name: "Share" }));
    expect(dialog.getByRole("button", { name: "Send" })).toBeDisabled();
    await userEvent.click(await dialog.findByRole("button", { name: /carol/ }));
    await userEvent.click(dialog.getByRole("button", { name: "Send" }));

    expect(await screen.findByRole("status")).toHaveTextContent("Sent to carol");
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    const [share] = requestsTo(fetchMock, "POST", "/api/v1/conversations/501/messages");
    expect(share?.body).toEqual({ clientMessageId: expect.any(String), postId: "7" });
  });

  it("shares a post with someone found by search, starting the conversation", async () => {
    // Filed under requests, so the dialog suggests no recent chat with dave.
    const { fetchMock } = dmServer({
      conversations: [conversation("502", "dave", { folder: "REQUESTS" })],
      threads: { "502": [] },
      extra: {
        "GET /api/v1/feed": feed,
        "GET /api/v1/search/users": () =>
          json(200, {
            items: [
              { id: "4", username: "dave", displayName: null, avatarUrl: null, followerCount: 1 },
            ],
          }),
        "POST /api/v1/conversations": () => json(201, conversation("502", "dave")),
      },
    });
    renderApp("/");
    const [card] = await screen.findAllByRole("article", { name: "Post by bob" });

    await userEvent.click(within(card!).getByRole("button", { name: "Share" }));
    const dialog = within(await screen.findByRole("dialog", { name: "Share" }));
    await userEvent.type(dialog.getByRole("searchbox", { name: "Search people" }), "da");
    await userEvent.click(await dialog.findByRole("button", { name: /dave/ }));
    await userEvent.click(dialog.getByRole("button", { name: "Send" }));

    expect(await screen.findByRole("status")).toHaveTextContent("Sent to dave");
    expect(requestsTo(fetchMock, "POST", "/api/v1/conversations")).toEqual([
      expect.objectContaining({ body: { username: "dave" } }),
    ]);
    const [share] = requestsTo(fetchMock, "POST", "/api/v1/conversations/502/messages");
    expect(share?.body).toEqual({ clientMessageId: expect.any(String), postId: "7" });
  });
});
