import type { components } from "./schema";

export type HealthResponse = components["schemas"]["HealthResponse"];

export const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL ?? "http://localhost:8080").replace(
  /\/+$/,
  "",
);

export class ApiError extends Error {
  constructor(
    readonly status: number,
    message: string,
  ) {
    super(message);
    this.name = "ApiError";
  }
}

/** All API calls go through here: one base URL, JSON, and cookies (needed later for refresh). */
export function apiFetch(path: string, init: RequestInit = {}): Promise<Response> {
  return fetch(`${API_BASE_URL}${path}`, {
    ...init,
    credentials: "include",
    headers: { Accept: "application/json", ...init.headers },
  });
}

/** 503 carries a DOWN health body, so both 200 and 503 are valid answers. */
export async function fetchHealth(): Promise<HealthResponse> {
  const response = await apiFetch("/api/v1/health");
  if (response.status === 200 || response.status === 503) {
    return (await response.json()) as HealthResponse;
  }
  throw new ApiError(response.status, `Unexpected health status ${response.status}`);
}
