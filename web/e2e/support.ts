import { readFile } from "node:fs/promises";
import path from "node:path";
import { expect, type APIRequestContext, type Page } from "@playwright/test";

export const API = "http://localhost:8080";
export const PASSWORD = "correct horse battery";

/** Creates an account through the API; returns its access token. */
export async function signupViaApi(request: APIRequestContext, username: string): Promise<string> {
  const response = await request.post(`${API}/api/v1/auth/signup`, {
    data: { username, email: `${username}@example.com`, password: PASSWORD },
  });
  expect(response.status()).toBe(201);
  return (await response.json()).accessToken;
}

/** Publishes a one-photo post the way the web app does (presigned upload, confirm, create); returns its id. */
export async function publishPost(
  request: APIRequestContext,
  accessToken: string,
  caption: string,
): Promise<string> {
  const auth = { Authorization: `Bearer ${accessToken}` };
  const image = await readFile(path.join(import.meta.dirname, "fixtures", "avatar.jpg"));
  const ticket = await (
    await request.post(`${API}/api/v1/media/upload-urls`, {
      headers: auth,
      data: { contentType: "image/jpeg", sizeBytes: image.length },
    })
  ).json();
  expect(
    (await request.put(ticket.uploadUrl, { headers: ticket.headers, data: image })).status(),
  ).toBe(200);
  expect(
    (
      await request.post(`${API}/api/v1/media/${ticket.mediaId}/confirm`, { headers: auth })
    ).status(),
  ).toBe(200);
  const post = await request.post(`${API}/api/v1/posts`, {
    headers: auth,
    data: { mediaIds: [ticket.mediaId], caption },
  });
  expect(post.status()).toBe(201);
  return (await post.json()).id;
}

export async function login(page: Page, username: string) {
  await page.goto("/login");
  await page.getByLabel("Username or email").fill(username);
  await page.getByLabel("Password").fill(PASSWORD);
  await page.getByRole("button", { name: "Log in" }).click();
  await expect(page.getByRole("button", { name: "Log out" })).toBeVisible();
}
