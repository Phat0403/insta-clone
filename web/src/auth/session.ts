import type { components } from "@/api/schema";

export type AuthResponse = components["schemas"]["AuthResponse"];
export type AccountSummary = components["schemas"]["AccountSummary"];

/**
 * The access token lives only in this module (memory), never in localStorage: an XSS bug cannot
 * read a token that is not stored anywhere persistent. The refresh token is an HttpOnly cookie
 * the page cannot read at all; reloading the page restores the session through it.
 */
let accessToken: string | null = null;
let refreshTimer: number | undefined;
let inFlight: Promise<AuthResponse | null> | null = null;
const listeners = new Set<(user: AccountSummary | null) => void>();

/** Refresh this long before the access token expires. */
const REFRESH_MARGIN_MS = 60_000;
const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL ?? "http://localhost:8080").replace(
  /\/+$/,
  "",
);

export function getAccessToken(): string | null {
  return accessToken;
}

/** Called whenever the session starts, refreshes or ends (null). */
export function onSessionChange(listener: (user: AccountSummary | null) => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

export function setSession(session: AuthResponse) {
  accessToken = session.accessToken;
  window.clearTimeout(refreshTimer);
  const delay = Math.max(session.expiresIn * 1000 - REFRESH_MARGIN_MS, 5_000);
  refreshTimer = window.setTimeout(() => void refreshSession(), delay);
  listeners.forEach((listener) => listener(session.user));
}

export function clearSession() {
  accessToken = null;
  window.clearTimeout(refreshTimer);
  listeners.forEach((listener) => listener(null));
}

/**
 * Exchanges the refresh cookie for a new session; null when there is no valid session.
 *
 * Single-flight: concurrent callers in this tab share one request. Across tabs a Web Lock
 * serializes refreshes: the cookie jar is shared, so a tab that waited sends the cookie the
 * previous tab just received instead of replaying a rotated one (which would trigger reuse
 * detection and log every tab out).
 */
export function refreshSession(): Promise<AuthResponse | null> {
  inFlight ??= withRefreshLock().finally(() => {
    inFlight = null;
  });
  return inFlight;
}

async function requestRefresh(): Promise<AuthResponse | null> {
  let response: Response;
  try {
    response = await fetch(`${API_BASE_URL}/api/v1/auth/refresh`, {
      method: "POST",
      credentials: "include",
      headers: { Accept: "application/json", "X-Requested-With": "fetch" },
    });
  } catch {
    // Network failure: keep the current state; the next call retries.
    return null;
  }
  if (!response.ok) {
    clearSession();
    return null;
  }
  const session = (await response.json()) as AuthResponse;
  setSession(session);
  return session;
}

async function withRefreshLock(): Promise<AuthResponse | null> {
  const locks = typeof navigator === "undefined" ? undefined : navigator.locks;
  return locks ? locks.request("auth-refresh", requestRefresh) : requestRefresh();
}
