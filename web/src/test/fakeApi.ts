import { vi } from "vitest";

export type Handler = (init: RequestInit | undefined, url: URL) => Response | Promise<Response>;

export function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": status >= 400 ? "application/problem+json" : "application/json" },
  });
}

/** A post image as the API returns it; unprocessed (served as uploaded) unless overridden. */
export function postMedia(id: string, overrides: Record<string, unknown> = {}) {
  return {
    id,
    url: `http://img.test/originals/${id}`,
    width: null,
    height: null,
    blurhash: null,
    variants: [],
    ...overrides,
  };
}

export function session(username: string, accessToken = `token-${username}`) {
  return { accessToken, expiresIn: 900, user: { id: "1", username } };
}

export function profile(username: string, overrides: Record<string, unknown> = {}) {
  return {
    id: "1",
    username,
    displayName: null,
    bio: null,
    postCount: 0,
    followerCount: 0,
    followingCount: 0,
    followedByMe: false,
    avatarUrl: null,
    ...overrides,
  };
}

/**
 * Stubs global fetch with handlers keyed by "METHOD /path". Unmatched requests fail the test.
 * Returns the mock so tests can inspect calls.
 */
export function fakeApi(handlers: Record<string, Handler>) {
  const fetchMock = vi.fn<typeof fetch>(async (input, init) => {
    const url = new URL(String(input));
    const key = `${init?.method ?? "GET"} ${url.pathname}`;
    const handler = handlers[key];
    if (!handler) {
      throw new Error(`Unexpected request ${key}`);
    }
    return handler(init, url);
  });
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}

export function headerOf(init: RequestInit | undefined, name: string): string | undefined {
  const headers = (init?.headers ?? {}) as Record<string, string>;
  return headers[name];
}
