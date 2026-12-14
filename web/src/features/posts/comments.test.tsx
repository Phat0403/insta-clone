import { fireEvent, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it } from "vitest";
import { clearSession } from "@/auth/session";
import { fakeApi, json, session } from "@/test/fakeApi";
import { renderApp } from "@/test/renderApp";

// ana (id 1) wrote the post; bob (id 2) and eve (id 3) are other users.
const USERS: Record<string, string> = { ana: "1", bob: "2", eve: "3" };
const signedInAs = (username: string) => () =>
  json(200, { ...session(username), user: { id: USERS[username]!, username } });
const author = (username: string) => ({
  id: USERS[username]!,
  username,
  displayName: null,
  avatarUrl: null,
});

function post(commentCount: number) {
  return {
    id: "900",
    author: author("ana"),
    caption: "",
    media: [{ id: "11", url: "http://img.test/originals/11" }],
    createdAt: "2026-12-14T10:00:00Z",
    likeCount: 0,
    likedByMe: false,
    commentCount,
  };
}

function comment(id: string, by: string, text: string) {
  return { id, postId: "900", author: author(by), text, createdAt: "2026-12-14T11:00:00Z" };
}

function commentRows() {
  return within(screen.getByRole("list", { name: "Comments" })).getAllByRole("listitem");
}

describe("comments", () => {
  afterEach(() => clearSession());

  it("adds a comment at the top, raises the count and clears the form", async () => {
    let sent: unknown;
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("bob"),
      "GET /api/v1/posts/900": () => json(200, post(1)),
      "GET /api/v1/posts/900/comments": () =>
        json(200, { items: [comment("1", "eve", "older")], nextCursor: null }),
      "POST /api/v1/posts/900/comments": (init) => {
        sent = JSON.parse(String(init?.body));
        return json(201, comment("2", "bob", "Nice shot!"));
      },
    });
    renderApp("/p/900");
    const input = await screen.findByLabelText("Add a comment");
    expect(screen.getByRole("button", { name: "Post" })).toBeDisabled();

    await userEvent.type(input, "  Nice shot!  ");
    await userEvent.click(screen.getByRole("button", { name: "Post" }));

    await screen.findByText("Nice shot!");
    expect(sent).toEqual({ text: "  Nice shot!  " });
    expect(commentRows().map((row) => row.textContent)).toEqual([
      expect.stringContaining("bobNice shot!"),
      expect.stringContaining("eveolder"),
    ]);
    expect(screen.getByTestId("comment-count")).toHaveTextContent("2 comments");
    expect(input).toHaveValue("");
  });

  it("counts characters after trimming and blocks more than 500", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("bob"),
      "GET /api/v1/posts/900": () => json(200, post(0)),
      "GET /api/v1/posts/900/comments": () => json(200, { items: [], nextCursor: null }),
    });
    renderApp("/p/900");
    const input = await screen.findByLabelText("Add a comment");

    fireEvent.change(input, { target: { value: `  ${"😀".repeat(500)}  ` } });
    expect(screen.getByTestId("comment-counter")).toHaveTextContent("500/500");
    expect(screen.getByRole("button", { name: "Post" })).toBeEnabled();

    fireEvent.change(input, { target: { value: "a".repeat(501) } });
    expect(screen.getByTestId("comment-counter")).toHaveTextContent("501/500");
    expect(screen.getByRole("button", { name: "Post" })).toBeDisabled();

    fireEvent.change(input, { target: { value: "    " } });
    expect(screen.getByRole("button", { name: "Post" })).toBeDisabled();
  });

  it("shows markup literally", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("bob"),
      "GET /api/v1/posts/900": () => json(200, post(1)),
      "GET /api/v1/posts/900/comments": () =>
        json(200, { items: [comment("1", "eve", "<b>hi</b>")], nextCursor: null }),
    });
    renderApp("/p/900");

    expect(await screen.findByText("<b>hi</b>")).toBeInTheDocument();
    expect(screen.getByRole("list", { name: "Comments" }).querySelector("b")).toBeNull();
  });

  it("offers delete on your own comments, and on every comment of your post", async () => {
    const comments = [comment("1", "eve", "from eve"), comment("2", "bob", "from bob")];
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("bob"),
      "GET /api/v1/posts/900": () => json(200, post(2)),
      "GET /api/v1/posts/900/comments": () => json(200, { items: comments, nextCursor: null }),
    });
    const { unmount } = renderApp("/p/900");

    await screen.findByText("from bob");
    expect(screen.getByRole("button", { name: "Delete comment by bob" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Delete comment by eve" })).not.toBeInTheDocument();
    unmount();
    clearSession();

    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("ana"),
      "GET /api/v1/posts/900": () => json(200, post(2)),
      "GET /api/v1/posts/900/comments": () => json(200, { items: comments, nextCursor: null }),
    });
    renderApp("/p/900");

    await screen.findByText("from bob");
    expect(screen.getByRole("button", { name: "Delete comment by bob" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Delete comment by eve" })).toBeInTheDocument();
  });

  it("removes a deleted comment and lowers the count", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("ana"),
      "GET /api/v1/posts/900": () => json(200, post(2)),
      "GET /api/v1/posts/900/comments": () =>
        json(200, {
          items: [comment("1", "eve", "spam"), comment("2", "bob", "kind words")],
          nextCursor: null,
        }),
      "DELETE /api/v1/comments/1": () => new Response(null, { status: 204 }),
    });
    renderApp("/p/900");

    await userEvent.click(await screen.findByRole("button", { name: "Delete comment by eve" }));

    expect(await screen.findByTestId("comment-count")).toHaveTextContent("1 comment");
    expect(screen.queryByText("spam")).not.toBeInTheDocument();
    expect(commentRows()).toHaveLength(1);
  });

  it("loads older comments on request", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("bob"),
      "GET /api/v1/posts/900": () => json(200, post(2)),
      "GET /api/v1/posts/900/comments": (_init, url) =>
        url.searchParams.get("cursor") === "older"
          ? json(200, { items: [comment("1", "eve", "first ever")], nextCursor: null })
          : json(200, { items: [comment("2", "eve", "newest")], nextCursor: "older" }),
    });
    renderApp("/p/900");

    await userEvent.click(await screen.findByRole("button", { name: "Load more comments" }));

    expect(await screen.findByText("first ever")).toBeInTheDocument();
    expect(commentRows()).toHaveLength(2);
    expect(screen.queryByRole("button", { name: "Load more comments" })).not.toBeInTheDocument();
  });
});
