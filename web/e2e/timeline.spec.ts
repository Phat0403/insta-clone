import { execFileSync } from "node:child_process";
import path from "node:path";
import { expect, test } from "@playwright/test";
import { API, login, publishPost, signupViaApi } from "./support";

const COMPOSE_FILE = path.resolve(import.meta.dirname, "../../deploy/compose.dev.yaml");

/** State of the post's `post.published` job, read from the compose Postgres. */
function publishedJobState(postId: string): string {
  return execFileSync(
    "docker",
    [
      "compose",
      "-f",
      COMPOSE_FILE,
      "exec",
      "-T",
      "postgres",
      "psql",
      "-U",
      "insta",
      "-d",
      "insta",
      "-tAc",
      `SELECT state FROM jobs WHERE type = 'post.published' AND payload->>'postId' = '${postId}'`,
    ],
    { encoding: "utf8" },
  ).trim();
}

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

  const postId = await publishPost(request, anaToken, `New from ${ana}`);
  const card = page.getByRole("article", { name: `Post by ${ana}` });
  await expect(async () => {
    await page.reload();
    await expect(card).toBeVisible({ timeout: 2_000 });
  }).toPass({ timeout: 30_000 });
  await expect(card).toContainText(`New from ${ana}`);
  // Delivered by fan-out, not only by the feed's Postgres fallback (which hides a failing fan-out).
  await expect.poll(() => publishedJobState(postId), { timeout: 30_000 }).toBe("SUCCEEDED");

  expect(
    (await request.delete(`${API}/api/v1/users/${ana}/follow`, { headers: asBob })).status(),
  ).toBe(200);
  await page.reload();
  await expect(page.getByText("Your feed is empty.")).toBeVisible();
  await expect(card).toHaveCount(0);
});
