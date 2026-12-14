import { readFile } from "node:fs/promises";
import path from "node:path";
import { expect, test, type APIRequestContext } from "@playwright/test";

const API = "http://localhost:8080";
const PASSWORD = "correct horse battery";

/** Signs up through the API and publishes a one-photo post the way the web app does; returns the post id. */
async function authorWithPost(request: APIRequestContext, username: string): Promise<string> {
  const signup = await request.post(`${API}/api/v1/auth/signup`, {
    data: { username, email: `${username}@example.com`, password: PASSWORD },
  });
  expect(signup.status()).toBe(201);
  const auth = { Authorization: `Bearer ${(await signup.json()).accessToken}` };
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
    data: { mediaIds: [ticket.mediaId], caption: "Like me" },
  });
  expect(post.status()).toBe(201);
  return (await post.json()).id;
}

test("like someone's post, still liked after a reload, unlike", async ({ page, request }) => {
  const suffix = Date.now().toString(36);
  const postId = await authorWithPost(request, `la_${suffix}`);
  const fan = `lb_${suffix}`;

  await page.goto("/signup");
  await page.getByLabel("Email").fill(`${fan}@example.com`);
  await page.getByLabel("Username").fill(fan);
  await page.getByLabel("Password").fill(PASSWORD);
  await page.getByRole("button", { name: "Sign up" }).click();
  await expect(page.getByRole("heading", { name: `Welcome, ${fan}` })).toBeVisible();

  await page.goto(`/p/${postId}`);
  const like = page.getByRole("button", { name: "Like" });
  const count = page.getByTestId("like-count");
  await expect(like).toHaveAttribute("aria-pressed", "false");
  await expect(count).toHaveText("0 likes");
  await expect(page.getByRole("button", { name: "Delete post" })).toHaveCount(0);

  const liked = page.waitForResponse((r) => r.url().endsWith(`/posts/${postId}/like`) && r.ok());
  await like.click();
  await liked;
  await expect(like).toHaveAttribute("aria-pressed", "true");
  await expect(count).toHaveText("1 like");

  await page.reload();
  await expect(like).toHaveAttribute("aria-pressed", "true");
  await expect(count).toHaveText("1 like");

  await like.click();
  await expect(like).toHaveAttribute("aria-pressed", "false");
  await expect(count).toHaveText("0 likes");
  await page.reload();
  await expect(count).toHaveText("0 likes");
});
