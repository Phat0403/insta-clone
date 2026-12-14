import { apiFetch, jsonBody, rawFetch, readJson } from "@/api/client";
import type { components } from "@/api/schema";
import { clearSession, setSession, type AuthResponse } from "./session";

export type SignupRequest = components["schemas"]["SignupRequest"];
export type LoginRequest = components["schemas"]["LoginRequest"];
export type Me = components["schemas"]["Me"];

export async function signup(body: SignupRequest): Promise<AuthResponse> {
  const session = await readJson<AuthResponse>(
    await rawFetch("/api/v1/auth/signup", jsonBody(body)),
  );
  setSession(session);
  return session;
}

export async function login(body: LoginRequest): Promise<AuthResponse> {
  const session = await readJson<AuthResponse>(
    await rawFetch("/api/v1/auth/login", jsonBody(body)),
  );
  setSession(session);
  return session;
}

/** Ends the server session and forgets the access token, even if the request fails. */
export async function logout(): Promise<void> {
  try {
    await rawFetch("/api/v1/auth/logout", {
      method: "POST",
      headers: { "X-Requested-With": "fetch" },
    });
  } finally {
    clearSession();
  }
}

export async function fetchMe(): Promise<Me> {
  return readJson<Me>(await apiFetch("/api/v1/me"));
}
