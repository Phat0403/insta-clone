import { act, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { clearSession } from "@/auth/session";
import { fakeApi, json, profile, session } from "@/test/fakeApi";
import { renderApp } from "@/test/renderApp";

const signedInAs = (username: string) => () => json(200, session(username));

/** jsdom has no IntersectionObserver; this one lets a test decide when the sentinel is visible. */
class TestIntersectionObserver {
  static instances: TestIntersectionObserver[] = [];
  constructor(private readonly callback: IntersectionObserverCallback) {
    TestIntersectionObserver.instances.push(this);
  }
  observe() {}
  disconnect() {}
  reveal() {
    this.callback(
      [{ isIntersecting: true } as IntersectionObserverEntry],
      this as unknown as IntersectionObserver,
    );
  }
}

function followersCount() {
  return within(screen.getByRole("list", { name: "Profile counts" })).getByRole("link", {
    name: /follower/,
  });
}

describe("following", () => {
  beforeEach(() => {
    TestIntersectionObserver.instances = [];
    vi.stubGlobal("IntersectionObserver", TestIntersectionObserver);
  });
  afterEach(() => clearSession());

  it("follows from the profile page and updates the button and count before the server answers", async () => {
    const serverAnswer = Promise.withResolvers<Response>();
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("bob"),
      "GET /api/v1/users/bob": () => json(200, profile("bob")),
      "GET /api/v1/users/ana_dev": () => json(200, profile("ana_dev", { followerCount: 3 })),
      "PUT /api/v1/users/ana_dev/follow": () => serverAnswer.promise,
    });
    renderApp("/ana_dev");

    await userEvent.click(await screen.findByRole("button", { name: "Follow" }));

    expect(await screen.findByRole("button", { name: "Following" })).toBeInTheDocument();
    expect(followersCount()).toHaveTextContent("4 followers");
    serverAnswer.resolve(json(200, { following: true, followerCount: 4 }));
    await vi.waitFor(() => expect(followersCount()).toHaveTextContent("4 followers"));
  });

  it("reverts the button and count and shows an error when following fails", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("bob"),
      "GET /api/v1/users/bob": () => json(200, profile("bob")),
      "GET /api/v1/users/ana_dev": () => json(200, profile("ana_dev", { followerCount: 3 })),
      "PUT /api/v1/users/ana_dev/follow": () =>
        json(500, { type: "about:blank", title: "Error", status: 500 }),
    });
    renderApp("/ana_dev");

    await userEvent.click(await screen.findByRole("button", { name: "Follow" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("Couldn't update");
    expect(screen.getByRole("button", { name: "Follow" })).toBeInTheDocument();
    expect(followersCount()).toHaveTextContent("3 followers");
  });

  it("shows no follow button on the own profile", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("ana_dev"),
      "GET /api/v1/users/ana_dev": () => json(200, profile("ana_dev")),
    });
    renderApp("/ana_dev");

    expect(await screen.findByRole("link", { name: "Edit profile" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /^Follow/ })).not.toBeInTheDocument();
  });

  it("lists followers with profile links and loads the next page when the bottom becomes visible", async () => {
    const user = (n: number, followedByMe = false) => ({
      id: String(n),
      username: `fan_${n}`,
      displayName: null,
      followedByMe,
    });
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("bob"),
      "GET /api/v1/users/ana_dev/followers": (_init, url) =>
        url.searchParams.get("cursor") === "page-2"
          ? json(200, { items: [user(3)], nextCursor: null })
          : json(200, {
              items: [user(1, true), user(2), { ...user(9), username: "bob" }],
              nextCursor: "page-2",
            }),
    });
    renderApp("/ana_dev/followers");

    expect(await screen.findByRole("link", { name: /fan_1/ })).toHaveAttribute("href", "/fan_1");
    const rows = screen.getAllByRole("listitem");
    expect(within(rows[0]!).getByRole("button", { name: "Following" })).toBeInTheDocument();
    expect(within(rows[2]!).queryByRole("button")).not.toBeInTheDocument();
    expect(screen.queryByText("fan_3")).not.toBeInTheDocument();

    act(() => TestIntersectionObserver.instances.at(-1)!.reveal());

    expect(await screen.findByRole("link", { name: /fan_3/ })).toHaveAttribute("href", "/fan_3");
  });
});
