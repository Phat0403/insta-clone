import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it } from "vitest";
import { clearSession } from "@/auth/session";
import { fakeApi, json, profile, session } from "@/test/fakeApi";
import { renderApp } from "@/test/renderApp";

const signedInAs = (username: string) => () => json(200, session(username));

describe("profile pages", () => {
  afterEach(() => clearSession());

  it("shows the own profile with counts, display name, bio and an edit button", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("ana_dev"),
      "GET /api/v1/users/ana_dev": () =>
        json(
          200,
          profile("ana_dev", {
            displayName: "Ana Nguyen",
            bio: "line one\nline two",
            followerCount: 1200,
          }),
        ),
    });
    renderApp("/ana_dev");

    expect(await screen.findByRole("heading", { name: "ana_dev" })).toBeInTheDocument();
    expect(screen.getByTestId("display-name")).toHaveTextContent("Ana Nguyen");
    expect(screen.getByTestId("bio").textContent).toBe("line one\nline two");
    expect(screen.getByTestId("bio")).toHaveClass("whitespace-pre-line");
    expect(
      within(screen.getByRole("list", { name: "Profile counts" })).getByText("1,200"),
    ).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Edit profile" })).toHaveAttribute(
      "href",
      "/accounts/edit",
    );
  });

  it("shows another user's profile without an edit button and falls back to the username", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("bob"),
      "GET /api/v1/users/ana_dev": () => json(200, profile("ana_dev")),
    });
    renderApp("/ana_dev");

    expect(await screen.findByRole("heading", { name: "ana_dev" })).toBeInTheDocument();
    expect(screen.getByTestId("display-name")).toHaveTextContent("ana_dev");
    expect(screen.queryByRole("link", { name: "Edit profile" })).not.toBeInTheDocument();
  });

  it("shows a not-found message for an unknown username", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("bob"),
      "GET /api/v1/users/nobody_here": () =>
        json(404, { type: "/problems/user-not-found", title: "User not found", status: 404 }),
    });
    renderApp("/nobody_here");

    expect(await screen.findByText("Sorry, this page isn't available.")).toBeInTheDocument();
  });

  it("renders markup in a bio as literal text", async () => {
    const markup = "<img src=x onerror=alert(1)>";
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("bob"),
      "GET /api/v1/users/ana_dev": () => json(200, profile("ana_dev", { bio: markup })),
    });
    renderApp("/ana_dev");

    const bio = await screen.findByTestId("bio");
    expect(bio.textContent).toBe(markup);
    expect(bio.querySelector("img")).toBeNull();
  });

  it("saves the profile and shows the new values on the profile page", async () => {
    let stored = profile("ana_dev", { displayName: "Ana", bio: "Hi" });
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("ana_dev"),
      "GET /api/v1/users/ana_dev": () => json(200, stored),
      "PATCH /api/v1/me/profile": (init) => {
        stored = { ...stored, ...(JSON.parse(String(init?.body)) as Record<string, string>) };
        return json(200, stored);
      },
    });
    renderApp("/accounts/edit");

    const name = await screen.findByLabelText("Name");
    expect(name).toHaveValue("Ana");
    await userEvent.clear(name);
    await userEvent.type(name, "Ana Nguyen");
    await userEvent.clear(screen.getByLabelText("Bio"));
    await userEvent.type(screen.getByLabelText("Bio"), "Coffee first");
    await userEvent.click(screen.getByRole("button", { name: "Save" }));

    expect(await screen.findByRole("heading", { name: "ana_dev" })).toBeInTheDocument();
    expect(screen.getByTestId("display-name")).toHaveTextContent("Ana Nguyen");
    expect(screen.getByTestId("bio")).toHaveTextContent("Coffee first");
  });

  it("counts characters as code points and keeps input when the API rejects the bio", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": signedInAs("ana_dev"),
      "GET /api/v1/users/ana_dev": () => json(200, profile("ana_dev")),
      "PATCH /api/v1/me/profile": () =>
        json(400, {
          type: "/problems/validation",
          title: "Invalid input",
          status: 400,
          errors: [{ field: "bio", message: "Bio must be at most 150 characters" }],
        }),
    });
    renderApp("/accounts/edit");

    const bio = await screen.findByLabelText("Bio");
    await userEvent.type(bio, "\u{1F600}\u{1F600}");
    expect(screen.getByTestId("bio-remaining")).toHaveTextContent("148");
    await userEvent.click(screen.getByRole("button", { name: "Save" }));

    expect(await screen.findByText("Bio must be at most 150 characters")).toHaveAttribute(
      "id",
      "bio-error",
    );
    expect(bio).toHaveValue("\u{1F600}\u{1F600}");
    expect(screen.getByRole("heading", { name: "Edit profile" })).toBeInTheDocument();
  });
});
