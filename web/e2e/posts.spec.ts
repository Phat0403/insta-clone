import path from "node:path";
import { expect, test } from "@playwright/test";
import { decodedImageWidth } from "./support";

const PASSWORD = "correct horse battery";
const fixture = (name: string) => path.join(import.meta.dirname, "fixtures", name);

test("create a two-photo post, see it in the grid, browse it, delete it", async ({ page }) => {
  const username = `po_${Date.now().toString(36)}`;
  await page.goto("/signup");
  await page.getByLabel("Email").fill(`${username}@example.com`);
  await page.getByLabel("Username").fill(username);
  await page.getByLabel("Password").fill(PASSWORD);
  await page.getByRole("button", { name: "Sign up" }).click();
  await expect(page.getByRole("heading", { name: `Welcome, ${username}` })).toBeVisible();

  await page.getByRole("link", { name: "Create" }).first().click();
  await page
    .getByLabel("Choose photos")
    .setInputFiles([fixture("avatar.jpg"), fixture("photo-blue.jpg")]);
  await page.getByLabel("Caption").fill("Two colours 🎨");
  await page.getByRole("button", { name: "Share" }).click();

  // The post page: first photo, then the second through the carousel.
  const first = page.getByRole("img", { name: `Photo 1 of 2 by ${username}` });
  await expect(first).toBeVisible();
  expect(await decodedImageWidth(first)).toBe(160);
  await page.getByRole("button", { name: "Next photo" }).click();
  const second = page.getByRole("img", { name: `Photo 2 of 2 by ${username}` });
  await expect(second).toBeVisible();
  expect(await decodedImageWidth(second)).toBe(320);
  await expect(page.getByTestId("caption")).toContainText("Two colours 🎨");
  const postUrl = page.url();

  // The profile: one post, first in the grid, marked as a carousel.
  await page.goto(`/${username}`);
  await expect(page.getByRole("list", { name: "Profile counts" })).toContainText("1 post");
  const grid = page.getByRole("list", { name: "Posts" });
  await expect(grid.getByRole("link")).toHaveCount(1);
  await grid.getByRole("link", { name: "Post with 2 photos" }).click();
  await expect(page).toHaveURL(postUrl);

  await page.getByRole("button", { name: "More options" }).click();
  await page.getByRole("menuitem", { name: "Delete post" }).click();
  await page.getByRole("button", { name: "Delete", exact: true }).click();

  await expect(page).toHaveURL(new RegExp(`/${username}$`));
  await expect(page.getByText("No posts yet")).toBeVisible();
  await expect(page.getByRole("list", { name: "Profile counts" })).toContainText("0 posts");
  await page.goto(postUrl);
  await expect(
    page.getByRole("heading", { name: "Sorry, this post isn't available." }),
  ).toBeVisible();
});
