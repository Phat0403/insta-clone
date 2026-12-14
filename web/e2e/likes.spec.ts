import { expect, test, type APIRequestContext, type Page } from "@playwright/test";
import { getPost, login, PASSWORD, publishPost, signupViaApi } from "./support";

/**
 * Like counts reach other reads through a buffer the worker flushes every 5 s: wait (at most 10 s)
 * until the API returns the count, then reload once and check the page shows it. Polling with
 * reloads instead would reload many times, and a reload can abort a session refresh mid-rotation.
 */
async function expectCountAfterFlush(
  page: Page,
  request: APIRequestContext,
  token: string,
  postId: string,
  likes: number,
) {
  await expect
    .poll(async () => (await getPost(request, token, postId)).likeCount, { timeout: 10_000 })
    .toBe(likes);
  await page.reload();
  await expect(page.getByTestId("like-count")).toHaveText(
    likes === 1 ? "1 like" : `${likes} likes`,
  );
}

test("like someone's post, still liked after a reload, unlike", async ({ page, request }) => {
  const suffix = Date.now().toString(36);
  const authorToken = await signupViaApi(request, `la_${suffix}`);
  const postId = await publishPost(request, authorToken, "Like me");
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

  // The liked state is immediate; the count follows within the flush interval.
  await page.reload();
  await expect(like).toHaveAttribute("aria-pressed", "true");
  await expectCountAfterFlush(page, request, authorToken, postId, 1);

  await like.click();
  await expect(like).toHaveAttribute("aria-pressed", "false");
  await expect(count).toHaveText("0 likes");
  await expectCountAfterFlush(page, request, authorToken, postId, 0);
});

test("one user's like reaches another reader's count within 10 seconds", async ({
  browser,
  page,
  request,
}) => {
  const suffix = Date.now().toString(36);
  const postId = await publishPost(
    request,
    await signupViaApi(request, `lc_${suffix}`),
    "Count me",
  );
  const ana = `ld_${suffix}`;
  const bob = `le_${suffix}`;
  await signupViaApi(request, ana);
  const bobToken = await signupViaApi(request, bob);

  await login(page, ana);
  await page.goto(`/p/${postId}`);
  await expect(page.getByTestId("like-count")).toHaveText("0 likes");
  await page.getByRole("button", { name: "Like" }).click();
  await expect(page.getByRole("button", { name: "Like" })).toHaveAttribute("aria-pressed", "true");
  await expect(page.getByTestId("like-count")).toHaveText("1 like");

  const bobContext = await browser.newContext();
  const bobPage = await bobContext.newPage();
  await login(bobPage, bob);
  await bobPage.goto(`/p/${postId}`);
  await expectCountAfterFlush(bobPage, request, bobToken, postId, 1);
  await expect(bobPage.getByRole("button", { name: "Like" })).toHaveAttribute(
    "aria-pressed",
    "false",
  );
  await bobContext.close();
});
