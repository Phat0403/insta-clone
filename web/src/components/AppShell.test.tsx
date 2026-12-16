import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { clearSession } from "@/auth/session";
import { fakeApi, json, profile, session } from "@/test/fakeApi";
import { renderApp } from "@/test/renderApp";

/** Signed in as ana_dev on the home feed; search finds `cat`. */
function setUp() {
  fakeApi({
    "POST /api/v1/auth/refresh": () => json(200, session("ana_dev")),
    "GET /api/v1/feed": () => json(200, { items: [], nextCursor: null }),
    "GET /api/v1/users/ana_dev": () => json(200, profile("ana_dev")),
    "GET /api/v1/search/users": () =>
      json(200, {
        items: [
          { id: "2", username: "cat", displayName: "Cat", avatarUrl: null, followerCount: 3 },
        ],
      }),
    "GET /api/v1/users/cat": () => json(200, profile("cat")),
    "GET /api/v1/users/cat/posts": () => json(200, { items: [], nextCursor: null }),
  });
  renderApp("/");
  return userEvent.setup();
}

const mainNav = () => screen.findByRole("navigation", { name: "Main" });

describe("app shell", () => {
  afterEach(() => {
    clearSession();
    localStorage.clear();
    document.documentElement.classList.remove("dark");
  });

  it("names every item in the sidebar, the rail and the phone bars", async () => {
    setUp();
    const nav = within(await mainNav());

    for (const name of ["Home", "Create", "ana_dev"]) {
      expect(nav.getByRole("link", { name })).toBeInTheDocument();
    }
    expect(nav.getByRole("link", { name: "Messages" })).toHaveAttribute("href", "/direct/inbox");
    expect(nav.getByRole("button", { name: "Search" })).toBeInTheDocument();
    expect(nav.getByRole("button", { name: "More" })).toHaveAttribute("aria-haspopup", "menu");
    for (const name of ["Explore", "Reels", "Notifications"]) {
      expect(nav.getByRole("button", { name })).toHaveAttribute("aria-disabled", "true");
    }

    const mobile = within(screen.getByRole("navigation", { name: "Main mobile" }));
    for (const name of ["Home", "Create", "ana_dev"]) {
      expect(mobile.getByRole("link", { name })).toBeInTheDocument();
    }
    for (const name of ["Explore", "Reels"]) {
      expect(mobile.getByRole("button", { name })).toHaveAttribute("aria-disabled", "true");
    }

    const topBar = within(screen.getByRole("banner"));
    expect(topBar.getByRole("combobox", { name: "Search users" })).toBeInTheDocument();
    expect(topBar.getByRole("button", { name: "Notifications" })).toHaveAttribute(
      "aria-disabled",
      "true",
    );
    expect(topBar.getByRole("link", { name: "Messages" })).toHaveAttribute("href", "/direct/inbox");
    expect(topBar.getByRole("button", { name: "More" })).toBeInTheDocument();
  });

  it("marks the current page's item as active", async () => {
    const user = setUp();
    const nav = within(await mainNav());

    expect(nav.getByRole("link", { name: "Home" })).toHaveAttribute("aria-current", "page");
    expect(nav.getByRole("link", { name: "Create" })).not.toHaveAttribute("aria-current");

    await user.click(nav.getByRole("link", { name: "Create" }));

    expect(nav.getByRole("link", { name: "Create" })).toHaveAttribute("aria-current", "page");
    expect(nav.getByRole("link", { name: "Home" })).not.toHaveAttribute("aria-current");
  });

  it("opens the More menu from the keyboard and returns focus to More on Escape", async () => {
    const user = setUp();
    const more = within(await mainNav()).getByRole("button", { name: "More" });

    more.focus();
    await user.keyboard("{Enter}");

    const menu = screen.getByRole("menu");
    expect(more).toHaveAttribute("aria-expanded", "true");
    expect(within(menu).getByRole("menuitem", { name: "Log out" })).toBeInTheDocument();
    expect(within(menu).getByRole("menuitem", { name: "Settings" })).toHaveFocus();
    await user.keyboard("{ArrowDown}");
    expect(within(menu).getByRole("menuitem", { name: "Your activity" })).toHaveFocus();
    await user.keyboard("{ArrowUp}{ArrowUp}");
    expect(within(menu).getByRole("menuitem", { name: "Log out" })).toHaveFocus();

    await user.keyboard("{Escape}");
    expect(screen.queryByRole("menu")).not.toBeInTheDocument();
    expect(more).toHaveFocus();
    expect(more).toHaveAttribute("aria-expanded", "false");

    await user.click(more);
    expect(screen.getByRole("menu")).toBeInTheDocument();
    await user.click(document.body);
    expect(screen.queryByRole("menu")).not.toBeInTheDocument();
  });

  it("switches the appearance from the More menu and remembers it", async () => {
    vi.stubGlobal("matchMedia", () => ({ matches: false }));
    const user = setUp();
    await user.click(within(await mainNav()).getByRole("button", { name: "More" }));

    await user.click(screen.getByRole("menuitem", { name: "Switch appearance" }));

    expect(document.documentElement).toHaveClass("dark");
    expect(localStorage.getItem("theme")).toBe("dark");
    expect(screen.queryByRole("menu")).not.toBeInTheDocument();
  });

  it("opens the search panel with the box focused and closes it", async () => {
    const user = setUp();
    const searchButton = within(await mainNav()).getByRole("button", { name: "Search" });

    await user.click(searchButton);
    const panel = screen.getByRole("region", { name: "Search" });
    expect(within(panel).getByRole("combobox", { name: "Search users" })).toHaveFocus();
    expect(searchButton).toHaveAttribute("aria-expanded", "true");

    await user.keyboard("{Escape}");
    expect(screen.queryByRole("region", { name: "Search" })).not.toBeInTheDocument();
    expect(searchButton).toHaveFocus();

    await user.click(searchButton);
    await user.click(searchButton);
    expect(screen.queryByRole("region", { name: "Search" })).not.toBeInTheDocument();

    await user.click(searchButton);
    await user.click(document.body);
    expect(screen.queryByRole("region", { name: "Search" })).not.toBeInTheDocument();
  });

  it("closes the search panel after a result is chosen", async () => {
    const user = setUp();
    await user.click(within(await mainNav()).getByRole("button", { name: "Search" }));
    const panel = screen.getByRole("region", { name: "Search" });

    await user.type(within(panel).getByRole("combobox", { name: "Search users" }), "ca");
    await user.click(await within(panel).findByRole("option", { name: /cat/ }));

    expect(await screen.findByRole("heading", { name: "cat" })).toBeInTheDocument();
    expect(screen.queryByRole("region", { name: "Search" })).not.toBeInTheDocument();
  });
});
