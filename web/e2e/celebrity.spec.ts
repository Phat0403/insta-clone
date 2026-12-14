import { execFileSync } from "node:child_process";
import path from "node:path";
import { expect, test } from "@playwright/test";
import { API, createPost, getPost, login, signupViaApi } from "./support";

const COMPOSE_FILE = path.resolve(import.meta.dirname, "../../deploy/compose.dev.yaml");

/** One value from the compose Postgres. */
function sql(query: string): string {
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
      query,
    ],
    { encoding: "utf8" },
  ).trim();
}

// The compose stack runs the worker with the e2e profile: celebrity threshold 3, reclassified every 2 s.
test("a pull author's posts merge into the feed newest first, without duplicates while scrolling", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  const suffix = Date.now().toString(36);
  const celebrity = `ce_${suffix}`;
  const regular = `re_${suffix}`;
  const viewer = `vw_${suffix}`;
  const celebrityToken = await signupViaApi(request, celebrity);
  const regularToken = await signupViaApi(request, regular);
  const viewerToken = await signupViaApi(request, viewer);

  const follow = async (token: string, username: string) =>
    expect(
      (
        await request.put(`${API}/api/v1/users/${username}/follow`, {
          headers: { Authorization: `Bearer ${token}` },
        })
      ).status(),
    ).toBe(200);
  for (let i = 0; i < 3; i++) {
    await follow(await signupViaApi(request, `fan${i}_${suffix}`), celebrity);
  }
  await expect
    .poll(() => sql(`SELECT pull_author FROM users WHERE username = '${celebrity}'`), {
      timeout: 30_000,
    })
    .toBe("t");

  const postIds: string[] = [];
  for (let i = 0; i < 12; i++) {
    postIds.push(await createPost(request, celebrityToken, `Celebrity ${i}`));
    postIds.push(await createPost(request, regularToken, `Regular ${i}`));
  }
  for (const id of postIds) {
    await expect
      .poll(async () => (await getPost(request, viewerToken, id)).httpStatus, { timeout: 60_000 })
      .toBe(200);
  }
  await follow(viewerToken, regular);
  await follow(viewerToken, celebrity);

  await login(page, viewer);
  const articles = page.getByRole("article");
  await expect(articles.first()).toHaveAttribute("aria-label", `Post by ${regular}`);
  await expect(async () => {
    await page.mouse.wheel(0, 4_000);
    await expect(page.getByText("You're all caught up")).toBeVisible({ timeout: 1_000 });
  }).toPass({ timeout: 30_000 });

  const shown = await articles.evaluateAll((cards) =>
    cards.map((card) => card.querySelector('a[href^="/p/"]')?.getAttribute("href")?.slice(3) ?? ""),
  );
  expect(new Set(shown).size).toBe(shown.length);
  expect(shown).toEqual([...postIds].sort((a, b) => (BigInt(b) > BigInt(a) ? 1 : -1)));
});
