import path from "node:path";
import { expect, test } from "@playwright/test";

const PASSWORD = "correct horse battery";

test("upload an avatar, see it on the profile, remove it", async ({ page }) => {
  const username = `av_${Date.now().toString(36)}`;
  await page.goto("/signup");
  await page.getByLabel("Email").fill(`${username}@example.com`);
  await page.getByLabel("Username").fill(username);
  await page.getByLabel("Password").fill(PASSWORD);
  await page.getByRole("button", { name: "Sign up" }).click();
  await expect(page.getByRole("heading", { name: `Welcome, ${username}` })).toBeVisible();

  await page.goto("/accounts/edit");
  await page
    .getByLabel("Choose a profile photo")
    .setInputFiles(path.join(import.meta.dirname, "fixtures/avatar.jpg"));
  const avatar = page.getByRole("img", { name: `${username}'s profile picture` });
  await expect(avatar).toBeVisible();
  const url = await avatar.getAttribute("src");
  expect(url).toMatch(/\/originals\/\d+$/);
  // The image is really served by object storage, decoded by the browser.
  expect(await avatar.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBe(160);

  await page.goto(`/${username}`);
  await expect(page.getByRole("img", { name: `${username}'s profile picture` })).toHaveAttribute(
    "src",
    url!,
  );

  await page.goto("/accounts/edit");
  await page.getByRole("button", { name: "Remove photo" }).click();
  await expect(page.getByRole("img")).toHaveCount(0);
  await page.goto(`/${username}`);
  await expect(page.getByRole("img")).toHaveCount(0);
  // Scoped to the page content: the navigation also shows the signed-in user's initial.
  await expect(
    page.getByRole("main").getByText(username[0]!.toUpperCase(), { exact: true }),
  ).toBeVisible();
});
