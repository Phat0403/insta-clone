import { expect, test } from "@playwright/test";
import { PASSWORD, decodedImageWidth, getPost, publishPost, signupViaApi } from "./support";

test("follow someone, see their post in the feed, like it there", async ({ page, request }) => {
  const suffix = Date.now().toString(36);
  const bob = `fb_${suffix}`;
  const ana = `fa_${suffix}`;
  const bobToken = await signupViaApi(request, bob);
  const postId = await publishPost(request, bobToken, `Hello from ${bob}`);

  await page.goto("/signup");
  await page.getByLabel("Email").fill(`${ana}@example.com`);
  await page.getByLabel("Username").fill(ana);
  await page.getByLabel("Password").fill(PASSWORD);
  await page.getByRole("button", { name: "Sign up" }).click();
  await expect(page.getByRole("heading", { name: `Welcome, ${ana}` })).toBeVisible();
  await expect(page.getByText("Your feed is empty.")).toBeVisible();

  await page.goto(`/${bob}`);
  await page.getByRole("button", { name: "Follow" }).click();
  await expect(page.getByRole("button", { name: "Following" })).toBeVisible();

  await page.getByRole("link", { name: "Home" }).first().click();
  const card = page.getByRole("article", { name: `Post by ${bob}` });
  await expect(card).toBeVisible();
  await expect(card).toContainText(`Hello from ${bob}`);
  expect(await decodedImageWidth(card.getByRole("img", { name: `Photo 1 of 1 by ${bob}` }))).toBe(
    160,
  );

  const like = card.getByRole("button", { name: "Like" });
  await like.click();
  await expect(like).toHaveAttribute("aria-pressed", "true");
  await expect(card.getByTestId("like-count")).toHaveText("1 like");
  // Other reads see the count once the worker flushed the like buffer (every 5 s).
  await expect
    .poll(async () => (await getPost(request, bobToken, postId)).likeCount, { timeout: 10_000 })
    .toBe(1);
  await page.reload();
  await expect(
    page.getByRole("article", { name: `Post by ${bob}` }).getByTestId("like-count"),
  ).toHaveText("1 like");
});
