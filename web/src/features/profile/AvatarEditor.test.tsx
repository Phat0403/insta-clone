import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { clearSession } from "@/auth/session";
import { fakeApi, json, profile, session } from "@/test/fakeApi";
import { FakeXhr } from "@/test/fakeXhr";
import { renderApp } from "@/test/renderApp";

const AVATAR = "http://img.test/originals/42";
const ticket = {
  mediaId: "42",
  uploadUrl: "http://storage.test/originals/42",
  method: "PUT",
  headers: { "Content-Type": "image/jpeg" },
  expiresAt: "2026-12-14T10:00:00Z",
};

describe("avatar on the edit profile page", () => {
  beforeEach(() => FakeXhr.install());
  afterEach(() => clearSession());

  it("uploads a photo, shows progress, and then shows the new avatar", async () => {
    let avatarUrl: string | null = null;
    fakeApi({
      "POST /api/v1/auth/refresh": () => json(200, session("ana_dev")),
      "GET /api/v1/users/ana_dev": () => json(200, profile("ana_dev", { avatarUrl })),
      "POST /api/v1/media/upload-urls": () => json(201, ticket),
      "POST /api/v1/media/42/confirm": () =>
        json(200, {
          id: "42",
          status: "UPLOADED",
          contentType: "image/jpeg",
          sizeBytes: 3,
          url: AVATAR,
        }),
      "PUT /api/v1/me/avatar": () => {
        avatarUrl = AVATAR;
        return json(200, profile("ana_dev", { avatarUrl }));
      },
    });
    renderApp("/accounts/edit");

    await userEvent.upload(
      await screen.findByLabelText("Choose a profile photo"),
      new File([new Uint8Array(3)], "me.jpg", { type: "image/jpeg" }),
    );

    expect(await screen.findByRole("img", { name: "ana_dev's profile picture" })).toHaveAttribute(
      "src",
      AVATAR,
    );
    expect(screen.getByRole("button", { name: "Remove photo" })).toBeInTheDocument();
    expect(FakeXhr.requests).toHaveLength(1);
  });

  it("shows why a file was refused and keeps the current avatar", async () => {
    const fetchMock = fakeApi({
      "POST /api/v1/auth/refresh": () => json(200, session("ana_dev")),
      "GET /api/v1/users/ana_dev": () => json(200, profile("ana_dev")),
    });
    renderApp("/accounts/edit");

    await userEvent.upload(
      await screen.findByLabelText("Choose a profile photo"),
      new File(["gif"], "a.gif", { type: "image/gif" }),
      { applyAccept: false },
    );

    expect(await screen.findByRole("alert")).toHaveTextContent("Choose a JPEG, PNG or WebP image.");
    expect(screen.queryByRole("img")).not.toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([url]) => String(url).includes("/media/"))).toBe(false);
  });

  it("removes the photo and falls back to the initial", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": () => json(200, session("ana_dev")),
      "GET /api/v1/users/ana_dev": () => json(200, profile("ana_dev", { avatarUrl: AVATAR })),
      "DELETE /api/v1/me/avatar": () => new Response(null, { status: 204 }),
    });
    renderApp("/accounts/edit");

    expect(
      await screen.findByRole("img", { name: "ana_dev's profile picture" }),
    ).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Remove photo" }));

    // Scoped to the page content: the navigation also shows the signed-in user's initial.
    expect(await within(screen.getByRole("main")).findByText("A")).toBeInTheDocument();
    expect(screen.queryByRole("img")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Remove photo" })).not.toBeInTheDocument();
  });
});
