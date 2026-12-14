import { act, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { clearSession } from "@/auth/session";
import { fakeApi, json, profile, session } from "@/test/fakeApi";
import { renderApp } from "@/test/renderApp";

const result = (username: string, displayName: string | null = null, followerCount = 0) => ({
  id: username,
  username,
  displayName,
  avatarUrl: null,
  followerCount,
});

/** Signed in as bob on the home feed, with search answering `items` and profiles for anyone. */
function setUp(items = [result("ana_dev", "Ana"), result("anabel", null, 12)]) {
  const fetchMock = fakeApi({
    "POST /api/v1/auth/refresh": () => json(200, session("bob")),
    "GET /api/v1/feed": () => json(200, { items: [], nextCursor: null }),
    "GET /api/v1/search/users": () => json(200, { items }),
    "GET /api/v1/users/ana_dev": () => json(200, profile("ana_dev")),
    "GET /api/v1/users/ana_dev/posts": () => json(200, { items: [], nextCursor: null }),
    "GET /api/v1/users/anabel": () => json(200, profile("anabel")),
    "GET /api/v1/users/anabel/posts": () => json(200, { items: [], nextCursor: null }),
  });
  renderApp("/");
  const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
  const searches = () =>
    fetchMock.mock.calls
      .map(([url]) => new URL(String(url)))
      .filter((url) => url.pathname === "/api/v1/search/users");
  return { user, searches };
}

describe("user search box", () => {
  beforeEach(() => vi.useFakeTimers({ shouldAdvanceTime: true }));
  afterEach(() => {
    vi.useRealTimers();
    clearSession();
  });

  it("sends one request after typing pauses, normalized, and none for one character", async () => {
    const { user, searches } = setUp();
    const box = await screen.findByRole("combobox", { name: "Search users" });

    await user.type(box, "@");
    await user.type(box, "A");
    await act(() => vi.advanceTimersByTimeAsync(500));
    expect(searches()).toHaveLength(0);
    expect(screen.queryByRole("listbox")).not.toBeInTheDocument();

    await user.type(box, "na");
    await act(() => vi.advanceTimersByTimeAsync(300));

    expect(await screen.findByRole("option", { name: /ana_dev/ })).toBeInTheDocument();
    expect(searches().map((url) => url.searchParams.get("q"))).toEqual(["ana"]);
  });

  it("opens a profile when a result is clicked", async () => {
    const { user } = setUp();
    const box = await screen.findByRole("combobox", { name: "Search users" });
    await user.type(box, "ana");
    await act(() => vi.advanceTimersByTimeAsync(300));

    const listbox = await screen.findByRole("listbox", { name: "Users" });
    expect(box).toHaveAttribute("aria-expanded", "true");
    expect(
      within(listbox)
        .getAllByRole("option")
        .map((o) => o.textContent),
    ).toEqual(["Aana_devAna", "Aanabel12 followers"]);
    await user.click(within(listbox).getByRole("option", { name: /anabel/ }));

    expect(await screen.findByRole("heading", { name: "anabel" })).toBeInTheDocument();
    expect(box).toHaveValue("");
  });

  it("says when nobody matches", async () => {
    const { user } = setUp([]);
    await user.type(await screen.findByRole("combobox", { name: "Search users" }), "zzz");
    await act(() => vi.advanceTimersByTimeAsync(300));

    expect(await screen.findByRole("status")).toHaveTextContent("No users found");
  });

  it("moves the highlight with the arrow keys and opens the highlighted user with Enter", async () => {
    const { user } = setUp();
    const box = await screen.findByRole("combobox", { name: "Search users" });
    await user.type(box, "ana");
    await act(() => vi.advanceTimersByTimeAsync(300));
    await screen.findByRole("listbox");

    await user.keyboard("{ArrowDown}");
    const options = screen.getAllByRole("option");
    expect(options[0]).toHaveAttribute("aria-selected", "true");
    expect(box).toHaveAttribute("aria-activedescendant", options[0]!.id);
    await user.keyboard("{ArrowUp}");
    expect(options[1]).toHaveAttribute("aria-selected", "true");
    await user.keyboard("{ArrowDown}{Enter}");

    expect(await screen.findByRole("heading", { name: "ana_dev" })).toBeInTheDocument();
  });

  it("closes with Escape and with a click elsewhere", async () => {
    const { user } = setUp();
    const box = await screen.findByRole("combobox", { name: "Search users" });
    await user.type(box, "ana");
    await act(() => vi.advanceTimersByTimeAsync(300));
    await screen.findByRole("listbox");

    await user.keyboard("{Escape}");
    expect(screen.queryByRole("listbox")).not.toBeInTheDocument();
    expect(box).toHaveAttribute("aria-expanded", "false");

    await user.type(box, "_");
    await act(() => vi.advanceTimersByTimeAsync(300));
    await screen.findByRole("listbox");
    await user.click(screen.getByRole("heading", { name: "Welcome, bob" }));
    expect(screen.queryByRole("listbox")).not.toBeInTheDocument();
  });
});
