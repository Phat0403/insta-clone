import type { components } from "./schema";
import { getAccessToken, refreshSession } from "@/auth/session";

export type HealthResponse = components["schemas"]["HealthResponse"];
export type Problem = components["schemas"]["Problem"];

export const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL ?? "http://localhost:8080").replace(
  /\/+$/,
  "",
);

/** A non-2xx API response; `problem` is the RFC 9457 body when the API sent one. */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly problem: Problem | null,
  ) {
    super(problem?.detail ?? problem?.title ?? `Request failed with status ${status}`);
    this.name = "ApiError";
  }

  /** Message for one field from a validation or conflict problem. */
  fieldError(field: string): string | undefined {
    return this.problem?.errors?.find((error) => error.field === field)?.message;
  }
}

/** Plain request to the API: base URL, JSON, cookies included (the refresh cookie lives on the API origin). */
export function rawFetch(path: string, init: RequestInit = {}): Promise<Response> {
  return fetch(`${API_BASE_URL}${path}`, {
    ...init,
    credentials: "include",
    headers: { Accept: "application/json", ...init.headers },
  });
}

function withBearer(init: RequestInit, token: string | null): RequestInit {
  return token ? { ...init, headers: { ...init.headers, Authorization: `Bearer ${token}` } } : init;
}

/**
 * Authenticated request. On 401 it refreshes the session once (shared with any concurrent caller)
 * and retries once; a second 401 is returned to the caller.
 */
export async function apiFetch(path: string, init: RequestInit = {}): Promise<Response> {
  const response = await rawFetch(path, withBearer(init, getAccessToken()));
  if (response.status !== 401) {
    return response;
  }
  const session = await refreshSession();
  return session ? rawFetch(path, withBearer(init, session.accessToken)) : response;
}

/** Parses a JSON body, or throws {@link ApiError} with the problem details. */
export async function readJson<T>(response: Response): Promise<T> {
  if (response.ok) {
    return (await response.json()) as T;
  }
  throw await toApiError(response);
}

export async function toApiError(response: Response): Promise<ApiError> {
  const contentType = response.headers.get("Content-Type") ?? "";
  const problem = contentType.includes("json") ? ((await response.json()) as Problem) : null;
  return new ApiError(response.status, problem);
}

export function jsonBody(body: unknown): RequestInit {
  return {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  };
}

/** 503 carries a DOWN health body, so both 200 and 503 are valid answers. */
export async function fetchHealth(): Promise<HealthResponse> {
  const response = await rawFetch("/api/v1/health");
  if (response.status === 200 || response.status === 503) {
    return (await response.json()) as HealthResponse;
  }
  throw new ApiError(response.status, null);
}
