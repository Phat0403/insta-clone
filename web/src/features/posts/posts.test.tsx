import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { clearSession } from "@/auth/session";
import { fakeApi, json, postMedia, profile, session } from "@/test/fakeApi";
import { FakeXhr } from "@/test/fakeXhr";
import { renderApp } from "@/test/renderApp";
import { TestIntersectionObserver } from "@/test/testIntersectionObserver";

// ana_dev (id 1) authors the posts below; bob (id 2) does not.
const USER_IDS: Record<string, string> = { ana_dev: "1", bob: "2" };
const signedInAs = (username: string) => () =>
  json(200, { ...session(username), user: { id: USER_IDS[username]!, username } });

function post(overrides: Record<string, unknown> = {}) {
  return {
    id: "900",
    author: { id: "1", username: "ana_dev", displayName: null, avatarUrl: null },
    caption: "Sunset\nat the beach",
    media: [postMedia("11"), postMedia("12")],
    createdAt: "2026-12-14T10:00:00Z",
    likeCount: 3,
    likedByMe: false,
    commentCount: 0,
    status: "PUBLISHED",
    failureReason: null,
    ...overrides,
  };
}

function jpegs(count: number) {
  return Array.from(
    { length: count },
    (_, i) => new File([new Uint8Array(3)], `p${i}.jpg`, { type: "image/jpeg" }),
  );
}

/** Media endpoints that hand out ids 1, 2, 3… and confirm them. */
function mediaHandlers() {
  let next = 0;
  return {
    "POST /api/v1/media/upload-urls": () => {
      next += 1;
      return json(201, {
        mediaId: String(next),
        uploadUrl: `http://storage.test/originals/${next}`,
        method: "PUT",
        headers: { "Content-Type": "image/jpeg" },
        expiresAt: "2026-12-14T10:15:00Z",
      });
    },
    "POST /api/v1/media/1/confirm": () => json(200, uploaded("1")),
    "POST /api/v1/media/2/confirm": () => json(200, uploaded("2")),
  };
}

function uploaded(id: string) {
  return {
    id,
    status: "UPLOADED",
    contentType: "image/jpeg",
    sizeBytes: 3,
    url: `http://img.test/originals/${id}`,
  };
}

describe("create post page", () => {
  beforeEach(() => {
    FakeXhr.install();
    let blob = 0;
    vi.stubGlobal(
      "URL",
      Object.assign(URL, { createObjectURL: () => `blob:${++blob}`, revokeObjectURL: () => {} }),
    );
  });
  afterEach(() => clearSession());

  it("keeps at most 10 photos and says why", async () => {
    fakeApi({ "POST /api/v1/auth/refresh": signedInAs("ana_dev") });
    renderApp("/create");

    await userEvent.upload(await screen.findByLabelText("Choose photos"), jpegs(11));

    expect(
      within(screen.getByRole("list", { name: "Selected photos" })).getAllByRole("img"),
    ).toHaveLength(10);
    expect(screen.getByRole("alert")).toHaveTextContent("at most 10 photos");
    expect(screen.queryByLabelText("Choose photos")).not.toBeInTheDocument();
  });

  it("counts caption characters as the server does and blocks over-long captions", async () => {
    fakeApi({ "POST /api/v1/auth/refresh": signedInAs("ana_dev") });
    renderApp("/create");
    await userEvent.upload(await screen.findByLabelText("Choose photos"), jpegs(1));
    const caption = screen.getByLabelText("Caption");

    fireEvent.change(caption, { target: { value: "🌅".repeat(2_200) } });
    expect(screen.getByTestId("caption-counter")).toHaveTextContent("2,200/2,200");
    expect(screen.getByRole("button", { name: "Share" })).toBeEnabled();

    fireEvent.change(caption, { target: { value: "🌅".repeat(2_201) } });
    expect(screen.getByTestId("caption-counter")).toHaveTextContent("2,201/2,200");
    expect(screen.getByRole("button", { name: "Share" })).toBeDisabled();
  });

  it("reorders photos, publishes them in that order, and retries without uploading again", async () => {
    let attempts = 0;
    const bodies: unknown[] = [];
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("ana_dev"),
      ...mediaHandlers(),
      "POST /api/v1/posts": (init) => {
        bodies.push(JSON.parse(String(init?.body)));
        attempts += 1;
        return attempts === 1
          ? json(503, {
              type: "about:blank",
              title: "Unavailable",
              status: 503,
              detail: "Try again later.",
            })
          : json(201, post({ id: "77" }));
      },
      "GET /api/v1/posts/77": () => json(200, post({ id: "77" })),
      "GET /api/v1/posts/77/comments": () => json(200, { items: [], nextCursor: null }),
    });
    renderApp("/create");
    await userEvent.upload(await screen.findByLabelText("Choose photos"), jpegs(2));
    await userEvent.click(screen.getByRole("button", { name: "Move photo 2 left" }));
    await userEvent.type(screen.getByLabelText("Caption"), "Two photos");

    await userEvent.click(screen.getByRole("button", { name: "Share" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Try again later.");
    await userEvent.click(screen.getByRole("button", { name: "Share" }));

    expect(await screen.findByRole("img", { name: "Photo 1 of 2 by ana_dev" })).toBeInTheDocument();
    expect(FakeXhr.requests.map((request) => request.body)).toHaveLength(2);
    // Photo 2 was moved first, so it was uploaded first and got media id 1.
    expect((FakeXhr.requests[0]!.body as File).name).toBe("p1.jpg");
    expect(bodies).toEqual([
      { mediaIds: ["1", "2"], caption: "Two photos" },
      { mediaIds: ["1", "2"], caption: "Two photos" },
    ]);
  });
});

describe("post page", () => {
  afterEach(() => clearSession());

  it("moves through the carousel with the arrows and dots", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("bob"),
      "GET /api/v1/posts/900": () => json(200, post()),
      "GET /api/v1/posts/900/comments": () => json(200, { items: [], nextCursor: null }),
    });
    renderApp("/p/900");

    expect(await screen.findByRole("img", { name: "Photo 1 of 2 by ana_dev" })).toHaveAttribute(
      "src",
      "http://img.test/originals/11",
    );
    expect(screen.queryByRole("button", { name: "Previous photo" })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Next photo" }));
    expect(screen.getByRole("img", { name: "Photo 2 of 2 by ana_dev" })).toHaveAttribute(
      "src",
      "http://img.test/originals/12",
    );
    expect(screen.queryByRole("button", { name: "Next photo" })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Show photo 1" }));
    expect(screen.getByRole("img", { name: "Photo 1 of 2 by ana_dev" })).toBeInTheDocument();
    expect(screen.getByTestId("caption")).toHaveTextContent("ana_devSunset at the beach");
  });

  it("offers delete only to the author", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("bob"),
      "GET /api/v1/posts/900": () => json(200, post()),
      "GET /api/v1/posts/900/comments": () => json(200, { items: [], nextCursor: null }),
    });
    renderApp("/p/900");

    await screen.findByRole("img", { name: "Photo 1 of 2 by ana_dev" });
    const options = screen.getByRole("button", { name: "More options" });
    expect(options).toHaveAttribute("aria-disabled", "true");
    expect(options).not.toHaveAttribute("aria-haspopup");
    await userEvent.click(options);
    expect(screen.queryByRole("menu")).not.toBeInTheDocument();
    expect(screen.queryByRole("menuitem", { name: "Delete post" })).not.toBeInTheDocument();
  });

  it("closes the post menu on Cancel and on Escape, back on its button", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("ana_dev"),
      "GET /api/v1/posts/900": () => json(200, post()),
      "GET /api/v1/posts/900/comments": () => json(200, { items: [], nextCursor: null }),
    });
    renderApp("/p/900");
    const options = await screen.findByRole("button", { name: "More options" });

    await userEvent.click(options);
    expect(options).toHaveAttribute("aria-expanded", "true");
    expect(screen.getByRole("menuitem", { name: "Delete post" })).toHaveFocus();
    await userEvent.keyboard("{ArrowDown}");
    expect(screen.getByRole("menuitem", { name: "Cancel" })).toHaveFocus();
    await userEvent.keyboard("{Enter}");
    expect(screen.queryByRole("menu")).not.toBeInTheDocument();
    expect(screen.queryByRole("alertdialog")).not.toBeInTheDocument();

    await userEvent.click(options);
    await userEvent.keyboard("{Escape}");
    expect(screen.queryByRole("menu")).not.toBeInTheDocument();
    expect(options).toHaveFocus();
  });

  it("deletes after confirmation and goes back to the profile", async () => {
    const fetchMock = fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("ana_dev"),
      "GET /api/v1/posts/900": () => json(200, post()),
      "GET /api/v1/posts/900/comments": () => json(200, { items: [], nextCursor: null }),
      "DELETE /api/v1/posts/900": () => new Response(null, { status: 204 }),
      "GET /api/v1/users/ana_dev": () => json(200, profile("ana_dev")),
      "GET /api/v1/users/ana_dev/posts": () => json(200, { items: [], nextCursor: null }),
    });
    renderApp("/p/900");

    await userEvent.click(await screen.findByRole("button", { name: "More options" }));
    await userEvent.click(screen.getByRole("menuitem", { name: "Delete post" }));
    expect(screen.getByRole("alertdialog")).toHaveTextContent("Delete this post?");
    await userEvent.click(screen.getByRole("button", { name: "Delete" }));

    expect(await screen.findByText("No posts yet")).toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([, init]) => init?.method === "DELETE")).toBe(true);
  });

  it("shows a not-found state for unknown posts", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("ana_dev"),
      "GET /api/v1/posts/404": () =>
        json(404, { type: "/problems/post-not-found", title: "Post not found", status: 404 }),
    });
    renderApp("/p/404");

    expect(
      await screen.findByRole("heading", { name: "Sorry, this post isn't available." }),
    ).toBeInTheDocument();
  });
});

describe("like button", () => {
  afterEach(() => clearSession());

  it("shows the like at once, then takes the server's count", async () => {
    const answer = Promise.withResolvers<Response>();
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("bob"),
      "GET /api/v1/posts/900": () => json(200, post()),
      "GET /api/v1/posts/900/comments": () => json(200, { items: [], nextCursor: null }),
      "PUT /api/v1/posts/900/like": () => answer.promise,
    });
    renderApp("/p/900");
    const like = await screen.findByRole("button", { name: "Like" });
    expect(like).toHaveAttribute("aria-pressed", "false");
    expect(screen.getByTestId("like-count")).toHaveTextContent("3 likes");

    await userEvent.click(like);

    expect(like).toHaveAttribute("aria-pressed", "true");
    expect(screen.getByTestId("like-count")).toHaveTextContent("4 likes");
    // Someone else liked meanwhile: the server's count wins.
    answer.resolve(json(200, { liked: true, likeCount: 5 }));
    expect(await screen.findByText("5 likes")).toBeInTheDocument();
    expect(like).toHaveAttribute("aria-pressed", "true");
  });

  it("rolls back when the request fails", async () => {
    const answer = Promise.withResolvers<Response>();
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("bob"),
      "GET /api/v1/posts/900": () => json(200, post({ likeCount: 1, likedByMe: true })),
      "GET /api/v1/posts/900/comments": () => json(200, { items: [], nextCursor: null }),
      "DELETE /api/v1/posts/900/like": () => answer.promise,
    });
    renderApp("/p/900");
    const like = await screen.findByRole("button", { name: "Like" });

    await userEvent.click(like);
    expect(like).toHaveAttribute("aria-pressed", "false");
    expect(screen.getByTestId("like-count")).toHaveTextContent("0 likes");
    answer.resolve(json(503, { type: "about:blank", title: "Unavailable", status: 503 }));

    expect(await screen.findByRole("alert")).toHaveTextContent("Couldn't update your like");
    expect(like).toHaveAttribute("aria-pressed", "true");
    expect(screen.getByTestId("like-count")).toHaveTextContent("1 like");
  });

  it("sends the wanted state on every click and keeps the newest", async () => {
    const answers: PromiseWithResolvers<Response>[] = [];
    const methods: string[] = [];
    const respond = (init: RequestInit | undefined) => {
      methods.push(init?.method ?? "GET");
      const answer = Promise.withResolvers<Response>();
      answers.push(answer);
      return answer.promise;
    };
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("bob"),
      "GET /api/v1/posts/900": () => json(200, post()),
      "GET /api/v1/posts/900/comments": () => json(200, { items: [], nextCursor: null }),
      "PUT /api/v1/posts/900/like": respond,
      "DELETE /api/v1/posts/900/like": respond,
    });
    const { queryClient } = renderApp("/p/900");
    const like = await screen.findByRole("button", { name: "Like" });

    await userEvent.click(like);
    await userEvent.click(like);
    expect(methods).toEqual(["PUT", "DELETE"]);
    // The unlike answers first, then the stale like answer arrives: the unlike stays.
    answers[1]!.resolve(json(200, { liked: false, likeCount: 3 }));
    await waitFor(() => expect(like).toHaveAttribute("aria-pressed", "false"));
    answers[0]!.resolve(json(200, { liked: true, likeCount: 4 }));
    await waitFor(() => expect(queryClient.isMutating()).toBe(0));

    expect(like).toHaveAttribute("aria-pressed", "false");
    expect(screen.getByTestId("like-count")).toHaveTextContent("3 likes");
  });
});

describe("profile grid", () => {
  beforeEach(() => TestIntersectionObserver.install());
  afterEach(() => clearSession());

  it("loads the next page when the end of the grid scrolls into view", async () => {
    const item = (id: number, mediaCount = 1) => ({
      id: String(id),
      thumbnailUrl: `http://img.test/originals/${id}`,
      mediaCount,
      status: "PUBLISHED",
      blurhash: null,
    });
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("bob"),
      "GET /api/v1/users/ana_dev": () => json(200, profile("ana_dev", { postCount: 3 })),
      "GET /api/v1/users/ana_dev/posts": (_init, url) =>
        url.searchParams.get("cursor") === "next"
          ? json(200, { items: [item(1)], nextCursor: null })
          : json(200, { items: [item(3, 2), item(2)], nextCursor: "next" }),
    });
    renderApp("/ana_dev");

    const grid = await screen.findByRole("list", { name: "Posts" });
    expect(
      within(grid)
        .getAllByRole("link")
        .map((link) => link.getAttribute("href")),
    ).toEqual(["/p/3", "/p/2"]);
    expect(within(grid).getByRole("link", { name: "Post with 2 photos" })).toBeInTheDocument();

    act(() => TestIntersectionObserver.instances.at(-1)!.reveal());

    await waitFor(() => expect(within(grid).getAllByRole("link")).toHaveLength(3));
    expect(within(grid).getAllByRole("link").at(-1)).toHaveAttribute("href", "/p/1");
  });

  it("shows an empty state for a user without posts", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("bob"),
      "GET /api/v1/users/ana_dev": () => json(200, profile("ana_dev")),
      "GET /api/v1/users/ana_dev/posts": () => json(200, { items: [], nextCursor: null }),
    });
    renderApp("/ana_dev");

    expect(await screen.findByText("No posts yet")).toBeInTheDocument();
    expect(screen.queryByRole("list", { name: "Posts" })).not.toBeInTheDocument();
  });
});
