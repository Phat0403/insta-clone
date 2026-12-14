import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { clearSession } from "@/auth/session";
import { timeAgo } from "@/lib/timeAgo";
import { fakeApi, json, postMedia, session } from "@/test/fakeApi";
import { renderApp } from "@/test/renderApp";
import { TestIntersectionObserver } from "@/test/testIntersectionObserver";

const signedIn = () => json(200, { ...session("ana"), user: { id: "1", username: "ana" } });

function post(id: string, overrides: Record<string, unknown> = {}) {
  return {
    id,
    author: { id: "2", username: "bob", displayName: null, avatarUrl: null },
    caption: `caption ${id}`,
    media: [postMedia(`m${id}`)],
    createdAt: new Date(Date.now() - 3 * 3_600_000).toISOString(),
    likeCount: 2,
    likedByMe: false,
    commentCount: 0,
    status: "PUBLISHED",
    failureReason: null,
    ...overrides,
  };
}

function cards() {
  return within(screen.getByRole("region", { name: "Feed" })).getAllByRole("article");
}

describe("home feed", () => {
  beforeEach(() => TestIntersectionObserver.install());
  afterEach(() => clearSession());

  it("welcomes a user with an empty feed and points to creating a post", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedIn,
      "GET /api/v1/feed": () => json(200, { items: [], nextCursor: null }),
    });
    renderApp("/");

    expect(await screen.findByRole("heading", { name: "Welcome, ana" })).toBeInTheDocument();
    expect(screen.getByText(/Follow people to see their posts here/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Share your first photo" })).toHaveAttribute(
      "href",
      "/create",
    );
  });

  it("shows each post's author, photo, likes, caption, comment link and age", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedIn,
      "GET /api/v1/feed": () =>
        json(200, { items: [post("7", { commentCount: 4 })], nextCursor: null }),
    });
    renderApp("/");

    const [card] = await screen.findAllByRole("article", { name: "Post by bob" });
    const inCard = within(card!);
    expect(inCard.getAllByRole("link", { name: "bob" })[0]).toHaveAttribute("href", "/bob");
    expect(inCard.getByRole("img", { name: "Photo 1 of 1 by bob" })).toHaveAttribute(
      "src",
      "http://img.test/originals/m7",
    );
    expect(inCard.getByTestId("like-count")).toHaveTextContent("2 likes");
    expect(inCard.getByText("caption 7")).toBeInTheDocument();
    expect(inCard.getByRole("link", { name: "View all 4 comments" })).toHaveAttribute(
      "href",
      "/p/7",
    );
    expect(inCard.getByText("3h")).toBeInTheDocument();
  });

  it("loads the next page when the end scrolls into view", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedIn,
      "GET /api/v1/feed": (_init, url) =>
        url.searchParams.get("cursor") === "page2"
          ? json(200, { items: [post("1")], nextCursor: null })
          : json(200, { items: [post("3"), post("2")], nextCursor: "page2" }),
    });
    renderApp("/");
    await screen.findByText("caption 3");
    expect(cards()).toHaveLength(2);

    act(() => TestIntersectionObserver.instances.at(-1)!.reveal());

    expect(await screen.findByText("caption 1")).toBeInTheDocument();
    expect(cards()).toHaveLength(3);
    expect(screen.getByText("You're all caught up")).toBeInTheDocument();
  });

  it("starts again from the newest posts when a cursor is rejected", async () => {
    let firstPages = 0;
    fakeApi({
      "POST /api/v1/auth/refresh": signedIn,
      "GET /api/v1/feed": (_init, url) => {
        if (url.searchParams.get("cursor")) {
          return json(400, {
            type: "/problems/invalid-cursor",
            title: "Invalid cursor",
            status: 400,
          });
        }
        firstPages += 1;
        return json(200, {
          items: [post(firstPages === 1 ? "old" : "fresh")],
          nextCursor: "stale",
        });
      },
    });
    renderApp("/");
    await screen.findByText("caption old");

    act(() => TestIntersectionObserver.instances.at(-1)!.reveal());

    expect(await screen.findByText("caption fresh")).toBeInTheDocument();
    expect(screen.queryByText("caption old")).not.toBeInTheDocument();
  });

  it("likes a post from the feed", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedIn,
      "GET /api/v1/feed": () => json(200, { items: [post("7")], nextCursor: null }),
      "PUT /api/v1/posts/7/like": () => json(200, { liked: true, likeCount: 3 }),
    });
    renderApp("/");

    await userEvent.click(await screen.findByRole("button", { name: "Like" }));

    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Like" })).toHaveAttribute("aria-pressed", "true"),
    );
    expect(screen.getByTestId("like-count")).toHaveTextContent("3 likes");
  });
});

describe("timeAgo", () => {
  const now = Date.parse("2026-12-14T12:00:00Z");

  it("uses Instagram-style short ages, then a date", () => {
    expect(timeAgo("2026-12-14T11:59:30Z", now)).toBe("now");
    expect(timeAgo("2026-12-14T11:55:00Z", now)).toBe("5m");
    expect(timeAgo("2026-12-14T09:00:00Z", now)).toBe("3h");
    expect(timeAgo("2026-12-12T12:00:00Z", now)).toBe("2d");
    expect(timeAgo("2026-11-01T12:00:00Z", now)).toBe("Nov 1");
  });
});
