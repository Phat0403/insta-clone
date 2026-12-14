import { expect, test } from "@playwright/test";
import { API, login, publishPost, signupViaApi } from "./support";

test("a followed user's new post reaches the feed, and leaves it after unfollowing", async ({
  page,
  request,
}) => {
  const suffix = Date.now().toString(36);
  const ana = `ta_${suffix}`;
  const bob = `tb_${suffix}`;
  const anaToken = await signupViaApi(request, ana);
  const bobToken = await signupViaApi(request, bob);
  const asBob = { Authorization: `Bearer ${bobToken}` };
  expect(
    (await request.put(`${API}/api/v1/users/${ana}/follow`, { headers: asBob })).status(),
  ).toBe(200);

  // Bob reads his feed first, so he has a timeline that fan-out delivers into.
  await login(page, bob);
  await expect(page.getByText("Your feed is empty.")).toBeVisible();

  await publishPost(request, anaToken, `New from ${ana}`);
  const card = page.getByRole("article", { name: `Post by ${ana}` });
  await expect(async () => {
    await page.reload();
    await expect(card).toBeVisible({ timeout: 2_000 });
  }).toPass({ timeout: 30_000 });
  await expect(card).toContainText(`New from ${ana}`);

  expect(
    (await request.delete(`${API}/api/v1/users/${ana}/follow`, { headers: asBob })).status(),
  ).toBe(200);
  await page.reload();
  await expect(page.getByText("Your feed is empty.")).toBeVisible();
  await expect(card).toHaveCount(0);
});
