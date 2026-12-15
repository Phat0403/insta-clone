import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { GoogleAccountsId } from "@/auth/googleIdentity";
import { clearSession } from "@/auth/session";
import { fakeApi, json, profile, session } from "@/test/fakeApi";
import { renderApp } from "@/test/renderApp";

const CLIENT_ID = "test-client.apps.googleusercontent.com";

const signedOut = () =>
  json(401, { type: "/problems/invalid-refresh-token", title: "Session expired", status: 401 });

/** Google Identity Services as the page sees it: the rendered button calls back with a credential. */
function stubGoogle() {
  let callback: ((response: { credential: string }) => void) | undefined;
  const id = {
    initialize: vi.fn<GoogleAccountsId["initialize"]>((config) => {
      callback = config.callback;
    }),
    renderButton: vi.fn<GoogleAccountsId["renderButton"]>((parent) => {
      const button = document.createElement("button");
      button.textContent = "Google account chooser";
      button.addEventListener("click", () => callback?.({ credential: "google-id-token" }));
      parent.appendChild(button);
    }),
  };
  vi.stubGlobal("google", { accounts: { id } });
  return id;
}

describe("Google sign-in", () => {
  afterEach(() => {
    clearSession();
    document.documentElement.classList.remove("dark");
  });

  it("shows an inert Continue with Google button and loads nothing from Google without a client ID", async () => {
    vi.stubEnv("VITE_GOOGLE_CLIENT_ID", "");
    const fetchMock = fakeApi({ "POST /api/v1/auth/refresh": signedOut });
    renderApp("/login");

    const button = await screen.findByRole("button", { name: "Continue with Google" });
    await userEvent.click(button);

    expect(button).toHaveAttribute("aria-disabled", "true");
    expect(document.querySelector('script[src^="https://accounts.google.com/"]')).toBeNull();
    expect(fetchMock.mock.calls.map(([url]) => new URL(String(url)).pathname)).toEqual([
      "/api/v1/auth/refresh",
    ]);
  });

  it("signs in with the Google credential and returns to the requested page", async () => {
    vi.stubEnv("VITE_GOOGLE_CLIENT_ID", CLIENT_ID);
    const google = stubGoogle();
    const fetchMock = fakeApi({
      "POST /api/v1/auth/refresh": signedOut,
      "POST /api/v1/auth/google": () => json(200, session("ana_dev")),
      "GET /api/v1/users/ana_dev": () => json(200, profile("ana_dev")),
    });
    renderApp("/login?next=%2Fana_dev");

    await userEvent.click(await screen.findByRole("button", { name: "Google account chooser" }));

    expect(await screen.findByRole("heading", { name: "ana_dev" })).toBeInTheDocument();
    const googleCall = fetchMock.mock.calls.find(([url]) => String(url).endsWith("/auth/google"));
    expect(JSON.parse(String(googleCall?.[1]?.body))).toEqual({ credential: "google-id-token" });
    expect(google.initialize).toHaveBeenCalledWith(
      expect.objectContaining({ client_id: CLIENT_ID, ux_mode: "popup" }),
    );
    expect(google.renderButton).toHaveBeenCalledWith(
      expect.any(HTMLElement),
      expect.objectContaining({ text: "continue_with", theme: "outline", width: 268 }),
    );
    expect(screen.queryByRole("button", { name: "Continue with Google" })).toBeNull();
  });

  it("uses Google's sign-up wording and the dark button in dark mode on the sign-up page", async () => {
    vi.stubEnv("VITE_GOOGLE_CLIENT_ID", CLIENT_ID);
    document.documentElement.classList.add("dark");
    const google = stubGoogle();
    fakeApi({ "POST /api/v1/auth/refresh": signedOut });
    renderApp("/signup");

    await waitFor(() =>
      expect(google.renderButton).toHaveBeenCalledWith(
        expect.any(HTMLElement),
        expect.objectContaining({ text: "signup_with", theme: "filled_black" }),
      ),
    );
  });

  it("shows the API's error and stays on the page when the credential is rejected", async () => {
    vi.stubEnv("VITE_GOOGLE_CLIENT_ID", CLIENT_ID);
    stubGoogle();
    fakeApi({
      "POST /api/v1/auth/refresh": signedOut,
      "POST /api/v1/auth/google": () =>
        json(401, {
          type: "/problems/invalid-google-credential",
          title: "Google sign-in failed",
          status: 401,
          detail: "Google sign-in could not be verified. Try again.",
        }),
    });
    renderApp("/login");

    await userEvent.click(await screen.findByRole("button", { name: "Google account chooser" }));

    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Google sign-in could not be verified. Try again.",
    );
    expect(screen.getByRole("button", { name: "Log in" })).toBeInTheDocument();
  });
});
