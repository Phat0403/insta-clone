import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { apiFetch } from "@/api/client";
import { fakeApi, headerOf, json, session } from "@/test/fakeApi";
import { clearSession, getAccessToken, refreshSession, setSession } from "./session";

describe("auth session and API client", () => {
  beforeEach(() => clearSession());
  afterEach(() => clearSession());

  it("refreshes once and retries once when the access token expired", async () => {
    setSession(session("ana", "expired"));
    const fetchMock = fakeApi({
      "GET /api/v1/me": (init) =>
        headerOf(init, "Authorization") === "Bearer fresh"
          ? json(200, { username: "ana" })
          : json(401, {}),
      "POST /api/v1/auth/refresh": () => json(200, session("ana", "fresh")),
    });

    const response = await apiFetch("/api/v1/me");

    expect(response.status).toBe(200);
    expect(fetchMock.mock.calls.map(([url]) => new URL(String(url)).pathname)).toEqual([
      "/api/v1/me",
      "/api/v1/auth/refresh",
      "/api/v1/me",
    ]);
    expect(getAccessToken()).toBe("fresh");
  });

  it("returns the 401 and signs out when the refresh fails too", async () => {
    setSession(session("ana", "expired"));
    const fetchMock = fakeApi({
      "GET /api/v1/me": () => json(401, {}),
      "POST /api/v1/auth/refresh": () => json(401, {}),
    });

    const response = await apiFetch("/api/v1/me");

    expect(response.status).toBe(401);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(getAccessToken()).toBeNull();
  });

  it("shares one refresh between concurrent requests", async () => {
    setSession(session("ana", "expired"));
    const fetchMock = fakeApi({
      "GET /api/v1/me": (init) =>
        headerOf(init, "Authorization") === "Bearer fresh" ? json(200, {}) : json(401, {}),
      // Held open until all three requests are waiting on it.
      "POST /api/v1/auth/refresh": async () => {
        await refreshGate.promise;
        return json(200, session("ana", "fresh"));
      },
    });
    const refreshGate = Promise.withResolvers<void>();

    const pending = Promise.all([
      apiFetch("/api/v1/me"),
      apiFetch("/api/v1/me"),
      apiFetch("/api/v1/me"),
    ]);
    await vi.waitFor(() =>
      expect(
        fetchMock.mock.calls.filter(([url]) => String(url).endsWith("/api/v1/me")),
      ).toHaveLength(3),
    );
    refreshGate.resolve();
    const responses = await pending;

    expect(responses.map((r) => r.status)).toEqual([200, 200, 200]);
    const refreshes = fetchMock.mock.calls.filter(([url]) => String(url).endsWith("/auth/refresh"));
    expect(refreshes).toHaveLength(1);
  });

  it("sends the CSRF header and cookies on refresh", async () => {
    const fetchMock = fakeApi({ "POST /api/v1/auth/refresh": () => json(200, session("ana")) });

    await refreshSession();

    const init = fetchMock.mock.calls[0]?.[1];
    expect(headerOf(init, "X-Requested-With")).toBe("fetch");
    expect(init?.credentials).toBe("include");
  });

  it("serializes refreshes across tabs with a Web Lock when available", async () => {
    const request = vi.fn((_name: string, task: () => Promise<unknown>) => task());
    vi.stubGlobal("navigator", { ...navigator, locks: { request } });
    fakeApi({ "POST /api/v1/auth/refresh": () => json(200, session("ana")) });

    await refreshSession();

    expect(request).toHaveBeenCalledWith("auth-refresh", expect.any(Function));
  });

  it("never stores the access token in web storage", async () => {
    fakeApi({
      "POST /api/v1/auth/refresh": () => json(200, session("ana", "secret-access-token")),
    });

    await refreshSession();

    const stored = [...Object.values(localStorage), ...Object.values(sessionStorage)].join("|");
    expect(getAccessToken()).toBe("secret-access-token");
    expect(stored).not.toContain("secret-access-token");
  });

  it("refreshes proactively a minute before the access token expires", async () => {
    vi.useFakeTimers();
    try {
      const fetchMock = fakeApi({
        "POST /api/v1/auth/refresh": () => json(200, session("ana", "next")),
      });
      setSession({ ...session("ana", "first"), expiresIn: 900 });

      await vi.advanceTimersByTimeAsync(839_000);
      expect(fetchMock).not.toHaveBeenCalled();
      await vi.advanceTimersByTimeAsync(2_000);

      expect(fetchMock).toHaveBeenCalledTimes(1);
      expect(getAccessToken()).toBe("next");
    } finally {
      vi.useRealTimers();
    }
  });
});
