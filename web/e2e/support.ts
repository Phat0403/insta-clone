import { readFile } from "node:fs/promises";
import path from "node:path";
import { expect, type APIRequestContext, type Locator, type Page } from "@playwright/test";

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

/**
 * Publishes a one-photo post the way the web app does (presigned upload, confirm, create), then
 * waits until the worker has processed it and others can see it; returns its id.
 */
export async function publishPost(
  request: APIRequestContext,
  accessToken: string,
  caption: string,
  fixture = "avatar.jpg",
): Promise<string> {
  const postId = await createPost(request, accessToken, caption, fixture);
  await expect
    .poll(async () => (await getPost(request, accessToken, postId)).status, { timeout: 30_000 })
    .toBe("PUBLISHED");
  return postId;
}

export async function getPost(request: APIRequestContext, accessToken: string, postId: string) {
  const response = await request.get(`${API}/api/v1/posts/${postId}`, {
    headers: { Authorization: `Bearer ${accessToken}` },
  });
  return { httpStatus: response.status(), ...(response.ok() ? await response.json() : {}) };
}

/** Uploads and creates a post without waiting for processing; returns its id. */
export async function createPost(
  request: APIRequestContext,
  accessToken: string,
  caption: string,
  fixture = "avatar.jpg",
): Promise<string> {
  const auth = { Authorization: `Bearer ${accessToken}` };
  const image = await readFile(path.join(import.meta.dirname, "fixtures", fixture));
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

/**
 * Pixel width of the file the browser selected. With a width-descriptor `srcset`, `naturalWidth`
 * is density-corrected to the layout slot, so a 160 px rendition and a 320 px one both report
 * the slot (about 600 px here) and cannot be told apart.
 */
export async function decodedImageWidth(image: Locator): Promise<number> {
  await expect
    .poll(() =>
      image.evaluate((img: HTMLImageElement) =>
        img.complete && img.currentSrc ? img.currentSrc : "",
      ),
    )
    .toMatch(/^https?:/);
  return image.evaluate(async (img: HTMLImageElement) => {
    const bitmap = await createImageBitmap(await (await fetch(img.currentSrc)).blob());
    const width = bitmap.width;
    bitmap.close();
    return width;
  });
}

export async function login(page: Page, username: string) {
  await page.goto("/login");
  await page.getByLabel("Username or email").fill(username);
  await page.getByLabel("Password").fill(PASSWORD);
  await page.getByRole("button", { name: "Log in" }).click();
  // The sidebar ("Main") from 768 px wide, the bottom tab bar ("Main mobile") below.
  await expect(page.getByRole("navigation", { name: /^Main( mobile)?$/ })).toBeVisible();
  // A session refresh can still be queued or running (the dev server's StrictMode runs the startup
  // refresh twice); navigating away mid-rotation would replay the old refresh token. Refreshes
  // hold the "auth-refresh" Web Lock, so taking it once waits for all of them.
  await page.evaluate(() => navigator.locks.request("auth-refresh", () => undefined));
}

/** Logs out through the sidebar's More menu. */
export async function logout(page: Page) {
  await page
    .getByRole("navigation", { name: "Main", exact: true })
    .getByRole("button", { name: "More", exact: true })
    .click();
  await page.getByRole("menuitem", { name: "Log out" }).click();
}
