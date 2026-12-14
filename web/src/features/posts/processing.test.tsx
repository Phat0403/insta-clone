import { act, fireEvent, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { clearSession } from "@/auth/session";
import { carouselAspectRatio, srcSetOf } from "@/media/imageSizing";
import { PostImage } from "@/media/PostImage";
import { fakeApi, json, postMedia, profile, session } from "@/test/fakeApi";
import { renderApp } from "@/test/renderApp";
import { TestIntersectionObserver } from "@/test/testIntersectionObserver";
import { PROCESSING_POLL_MS, processingPollInterval } from "./processing";

const signedInAsAuthor = () =>
  json(200, { ...session("ana_dev"), user: { id: "1", username: "ana_dev" } });

const processed = postMedia("11", {
  url: "http://img.test/m/ab/v1/master.webp",
  width: 3000,
  height: 4000,
  blurhash: "LKO2?U%2Tw=w]~RBVZRi};RPxuwH",
  variants: [
    { width: 320, url: "http://img.test/m/ab/v1/w320.webp" },
    { width: 640, url: "http://img.test/m/ab/v1/w640.webp" },
    { width: 1080, url: "http://img.test/m/ab/v1/w1080.webp" },
    { width: 1440, url: "http://img.test/m/ab/v1/master.webp" },
  ],
});

function post(overrides: Record<string, unknown> = {}) {
  return {
    id: "900",
    author: { id: "1", username: "ana_dev", displayName: null, avatarUrl: null },
    caption: "",
    media: [processed],
    createdAt: new Date().toISOString(),
    likeCount: 0,
    likedByMe: false,
    commentCount: 0,
    status: "PUBLISHED",
    failureReason: null,
    ...overrides,
  };
}

const noComments = () => json(200, { items: [], nextCursor: null });

beforeEach(() => TestIntersectionObserver.install());

describe("post images", () => {
  it("offer every processed size to the browser and size the box from the stored ratio", () => {
    expect(srcSetOf(processed)).toBe(
      "http://img.test/m/ab/v1/w320.webp 320w, http://img.test/m/ab/v1/w640.webp 640w, " +
        "http://img.test/m/ab/v1/w1080.webp 1080w, http://img.test/m/ab/v1/master.webp 1440w",
    );
    // Portrait 3:4 is kept; taller is clamped to 4:5, wider to 1.91:1.
    expect(carouselAspectRatio([processed])).toBe("0.8");
    expect(carouselAspectRatio([postMedia("1", { width: 4000, height: 3000 })])).toBe("1.3333");
    expect(carouselAspectRatio([postMedia("1", { width: 1000, height: 3000 })])).toBe("0.8");
    expect(carouselAspectRatio([postMedia("1", { width: 4000, height: 1000 })])).toBe("1.91");
    expect(carouselAspectRatio([postMedia("1")])).toBeUndefined();
  });

  it("show the blurhash until the image has loaded, with srcset and sizes on the image", () => {
    render(<PostImage media={processed} alt="Photo" />);
    const image = screen.getByRole("img", { name: "Photo" });

    expect(image).toHaveAttribute("srcset", srcSetOf(processed));
    expect(image).toHaveAttribute("sizes", "(max-width: 640px) 100vw, 600px");
    expect(image).toHaveAttribute("loading", "lazy");
    expect(screen.getByTestId("blurhash")).toBeInTheDocument();

    fireEvent.load(image);

    expect(screen.queryByTestId("blurhash")).not.toBeInTheDocument();
    expect(image).toHaveClass("opacity-100");
  });

  it("serve images from before processing as uploaded, without srcset", () => {
    render(<PostImage media={postMedia("7")} alt="Old photo" />);
    const image = screen.getByRole("img", { name: "Old photo" });

    expect(image).toHaveAttribute("src", "http://img.test/originals/7");
    expect(image).not.toHaveAttribute("srcset");
    expect(image).not.toHaveAttribute("sizes");
  });

  it("reserve the carousel's box from the first image before it loads", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAsAuthor,
      "GET /api/v1/posts/900": () => json(200, post()),
      "GET /api/v1/posts/900/comments": noComments,
    });
    renderApp("/p/900");

    const carousel = (await screen.findByRole("img", { name: /Photo 1 of 1/ })).closest(
      "[aria-roledescription=carousel]",
    );

    expect(carousel).toHaveStyle({ aspectRatio: "0.8" });
  });
});

describe("processing state", () => {
  afterEach(() => {
    vi.useRealTimers();
    clearSession();
  });

  it("polls only while a young post is processing", () => {
    const now = Date.parse("2026-12-14T10:00:30Z");
    const young = { status: "PROCESSING", createdAt: "2026-12-14T10:00:00Z" };
    const old = { status: "PROCESSING", createdAt: "2026-12-14T09:58:00Z" };
    const published = { status: "PUBLISHED", createdAt: "2026-12-14T10:00:00Z" };

    expect(processingPollInterval([published, young], now)).toBe(PROCESSING_POLL_MS);
    expect(processingPollInterval([published, old], now)).toBe(false);
    expect(processingPollInterval([], now)).toBe(false);
  });

  it("shows the author a processing post, then the photos once published, without a reload", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    let reads = 0;
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAsAuthor,
      "GET /api/v1/posts/900": () => {
        reads += 1;
        return json(
          200,
          reads === 1
            ? post({ status: "PROCESSING", media: [postMedia("11", { url: null })] })
            : post(),
        );
      },
      "GET /api/v1/posts/900/comments": noComments,
    });
    renderApp("/p/900");

    expect(await screen.findByText("Processing")).toBeInTheDocument();
    expect(screen.queryByRole("img", { name: /Photo 1/ })).not.toBeInTheDocument();

    await act(() => vi.advanceTimersByTimeAsync(PROCESSING_POLL_MS));

    expect(await screen.findByRole("img", { name: "Photo 1 of 1 by ana_dev" })).toBeInTheDocument();
    expect(screen.queryByText("Processing")).not.toBeInTheDocument();
    expect(reads).toBe(2);
  });

  it("stops polling after a minute and says to check back", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    let reads = 0;
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAsAuthor,
      "GET /api/v1/posts/900": () => {
        reads += 1;
        return json(
          200,
          post({
            status: "PROCESSING",
            media: [postMedia("11", { url: null })],
            createdAt: new Date(Date.now() - 61_000).toISOString(),
          }),
        );
      },
      "GET /api/v1/posts/900/comments": noComments,
    });
    renderApp("/p/900");

    expect(await screen.findByText(/Still processing/)).toBeInTheDocument();
    await act(() => vi.advanceTimersByTimeAsync(3 * PROCESSING_POLL_MS));
    expect(reads).toBe(1);
  });

  it("shows a failed post's reason with a delete action that returns to the profile", async () => {
    const deleted = vi.fn(() => new Response(null, { status: 204 }));
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAsAuthor,
      "GET /api/v1/posts/900": () =>
        json(
          200,
          post({
            status: "FAILED",
            failureReason: "This image is larger than 40 megapixels.",
            media: [postMedia("11", { url: null })],
          }),
        ),
      "GET /api/v1/posts/900/comments": noComments,
      "DELETE /api/v1/posts/900": deleted,
      "GET /api/v1/users/ana_dev": () => json(200, profile("ana_dev")),
      "GET /api/v1/users/ana_dev/posts": () => json(200, { items: [], nextCursor: null }),
    });
    renderApp("/p/900");

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("This post couldn't be published");
    expect(alert).toHaveTextContent("This image is larger than 40 megapixels.");

    await userEvent.click(within(alert).getByRole("button", { name: "Delete post" }));

    expect(deleted).toHaveBeenCalledTimes(1);
    expect(await screen.findByText("No posts yet")).toBeInTheDocument();
  });

  it("labels the author's processing and failed tiles in the grid", async () => {
    const tile = (id: string, status: string) => ({
      id,
      thumbnailUrl: status === "PUBLISHED" ? `http://img.test/m/${id}/v1/w640.webp` : null,
      mediaCount: 1,
      status,
      blurhash: status === "PUBLISHED" ? "LKO2?U%2Tw=w]~RBVZRi};RPxuwH" : null,
    });
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAsAuthor,
      "GET /api/v1/users/ana_dev": () => json(200, profile("ana_dev", { postCount: 1 })),
      "GET /api/v1/users/ana_dev/posts": () =>
        json(200, {
          items: [tile("3", "PROCESSING"), tile("2", "FAILED"), tile("1", "PUBLISHED")],
          nextCursor: null,
        }),
    });
    renderApp("/ana_dev");

    const grid = await screen.findByRole("list", { name: "Posts" });
    expect(
      within(grid)
        .getAllByRole("link")
        .map((link) => link.getAttribute("aria-label")),
    ).toEqual(["Post, processing", "Post, failed to publish", "Post"]);
  });
});
