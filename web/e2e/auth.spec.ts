import { expect, test } from "@playwright/test";

const PASSWORD = "correct horse battery";

test("sign up, stay signed in across a reload, log out, log back in", async ({ page }) => {
  const username = `e2e_${Date.now().toString(36)}`;

  await page.goto("/");
  await expect(page).toHaveURL(/\/login\?next=%2F$/);
  await page.getByRole("link", { name: "Sign up" }).click();

  await page.getByLabel("Email").fill(`${username}@example.com`);
  await page.getByLabel("Username").fill(username);
  await page.getByLabel("Password").fill(PASSWORD);
  await page.getByRole("button", { name: "Sign up" }).click();

  await expect(page.getByRole("heading", { name: `Welcome, ${username}` })).toBeVisible();
  await expect(page.getByRole("navigation", { name: "Main" })).toContainText(username);

  await page.reload();
  await expect(page.getByRole("heading", { name: `Welcome, ${username}` })).toBeVisible();

  await page.getByRole("button", { name: "Log out" }).click();
  await expect(page.getByRole("button", { name: "Log in" })).toBeVisible();
  await page.reload();
  await expect(page.getByRole("button", { name: "Log in" })).toBeVisible();

  await page.goto(`/${username}`);
  await page.getByLabel("Username or email").fill(username.toUpperCase());
  await page.getByLabel("Password").fill(PASSWORD);
  await page.getByRole("button", { name: "Log in" }).click();

  await expect(page).toHaveURL(new RegExp(`/${username}$`));
  await expect(page.getByRole("heading", { name: username, exact: true })).toBeVisible();
});

test("a taken username is shown next to the field", async ({ page }) => {
  const username = `e2e_${Date.now().toString(36)}_t`;
  for (const email of [`${username}@example.com`, `${username}.2@example.com`]) {
    await page.goto("/signup");
    await page.getByLabel("Email").fill(email);
    await page.getByLabel("Username").fill(username);
    await page.getByLabel("Password").fill(PASSWORD);
    await page.getByRole("button", { name: "Sign up" }).click();
    if (email.endsWith(".2@example.com")) break;
    await expect(page.getByRole("heading", { name: `Welcome, ${username}` })).toBeVisible();
    await page.getByRole("button", { name: "Log out" }).click();
    await expect(page.getByRole("button", { name: "Log in" })).toBeVisible();
  }

  await expect(page.locator("#username-error")).toHaveText("This username is already taken");
  await expect(page).toHaveURL(/\/signup$/);
});
