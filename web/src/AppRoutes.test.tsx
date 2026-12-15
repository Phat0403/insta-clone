import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it } from "vitest";
import { clearSession } from "@/auth/session";
import { fakeApi, json, profile, session } from "@/test/fakeApi";
import { renderApp } from "@/test/renderApp";

const signedOut = () =>
  json(401, { type: "/problems/invalid-refresh-token", title: "Session expired", status: 401 });

describe("routing and auth pages", () => {
  afterEach(() => clearSession());

  it("sends a signed-out visitor to log in and back to the page they asked for", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedOut,
      "POST /api/v1/auth/login": () => json(200, session("ana_dev")),
      "GET /api/v1/users/ana_dev": () => json(200, profile("ana_dev")),
    });
    renderApp("/ana_dev");

    await userEvent.type(await screen.findByLabelText("Username or email"), "ana_dev");
    await userEvent.type(screen.getByLabelText("Password"), "correct horse battery");
    await userEvent.click(screen.getByRole("button", { name: "Log in" }));

    expect(await screen.findByRole("heading", { name: "ana_dev" })).toBeInTheDocument();
  });

  it("restores the session on load without asking for credentials", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": () => json(200, session("ana_dev")),
      "GET /api/v1/feed": () => json(200, { items: [], nextCursor: null }),
    });
    renderApp("/");

    expect(await screen.findByRole("heading", { name: "Welcome, ana_dev" })).toBeInTheDocument();
  });

  it("shows a generic error for wrong credentials and stays on the login page", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedOut,
      "POST /api/v1/auth/login": () =>
        json(401, {
          type: "/problems/invalid-credentials",
          title: "Invalid credentials",
          status: 401,
          detail: "The username, email or password is incorrect.",
        }),
    });
    renderApp("/login");

    await userEvent.type(await screen.findByLabelText("Username or email"), "ana_dev");
    await userEvent.type(screen.getByLabelText("Password"), "wrong password");
    await userEvent.click(screen.getByRole("button", { name: "Log in" }));

    expect(
      await screen.findByText("The username, email or password is incorrect."),
    ).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Log in" })).toBeInTheDocument();
  });

  it("signs up and shows the home page with the username in the navigation", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedOut,
      "POST /api/v1/auth/signup": () => json(201, session("ana_dev")),
      "GET /api/v1/feed": () => json(200, { items: [], nextCursor: null }),
    });
    renderApp("/signup");

    await userEvent.type(await screen.findByLabelText("Email"), "ana@example.com");
    await userEvent.type(screen.getByLabelText("Username"), "ana_dev");
    await userEvent.type(screen.getByLabelText("Password"), "correct horse battery");
    await userEvent.click(screen.getByRole("button", { name: "Sign up" }));

    expect(await screen.findByRole("heading", { name: "Welcome, ana_dev" })).toBeInTheDocument();
    expect(screen.getByRole("navigation", { name: "Main" })).toHaveTextContent("ana_dev");
  });

  it("shows a taken username next to the username field and stays on sign-up", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedOut,
      "POST /api/v1/auth/signup": () =>
        json(409, {
          type: "/problems/username-taken",
          title: "Username taken",
          status: 409,
          errors: [{ field: "username", message: "This username is already taken" }],
        }),
    });
    renderApp("/signup");

    await userEvent.type(await screen.findByLabelText("Email"), "ana@example.com");
    await userEvent.type(screen.getByLabelText("Username"), "ana_dev");
    await userEvent.type(screen.getByLabelText("Password"), "correct horse battery");
    await userEvent.click(screen.getByRole("button", { name: "Sign up" }));

    const username = screen.getByLabelText("Username");
    expect(await screen.findByText("This username is already taken")).toHaveAttribute(
      "id",
      "username-error",
    );
    expect(username).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByRole("button", { name: "Sign up" })).toBeInTheDocument();
  });

  it("logs out to the login page", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": () => json(200, session("ana_dev")),
      "POST /api/v1/auth/logout": () => new Response(null, { status: 204 }),
    });
    renderApp("/");

    const nav = await screen.findByRole("navigation", { name: "Main" });
    await userEvent.click(within(nav).getByRole("button", { name: "More" }));
    await userEvent.click(within(nav).getByRole("menuitem", { name: "Log out" }));

    expect(await screen.findByRole("button", { name: "Log in" })).toBeInTheDocument();
  });
});
