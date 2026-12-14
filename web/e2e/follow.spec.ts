import { expect, test, type APIRequestContext, type Page } from "@playwright/test";

const API = "http://localhost:8080";
const PASSWORD = "correct horse battery";

async function signupViaApi(request: APIRequestContext, username: string) {
  const response = await request.post(`${API}/api/v1/auth/signup`, {
    data: { username, email: `${username}@example.com`, password: PASSWORD },
  });
  expect(response.status()).toBe(201);
}

async function login(page: Page, username: string) {
  await page.goto("/login");
  await page.getByLabel("Username or email").fill(username);
  await page.getByLabel("Password").fill(PASSWORD);
  await page.getByRole("button", { name: "Log in" }).click();
  await expect(page.getByRole("button", { name: "Log out" })).toBeVisible();
}

test("follow a user, see yourself in their followers, unfollow", async ({ page, request }) => {
  const suffix = Date.now().toString(36);
  const ana = `ana_${suffix}`;
  const bob = `bob_${suffix}`;
  await signupViaApi(request, ana);
  await signupViaApi(request, bob);

  await login(page, bob);
  await page.goto(`/${ana}`);
  const followers = page.getByRole("link", { name: /follower/ });
  await expect(followers).toHaveText("0 followers");

  await page.getByRole("button", { name: "Follow" }).click();
  await expect(page.getByRole("button", { name: "Following" })).toBeVisible();
  await expect(followers).toHaveText("1 follower");

  await page.reload();
  await expect(page.getByRole("button", { name: "Following" })).toBeVisible();

  await followers.click();
  await expect(page).toHaveURL(new RegExp(`/${ana}/followers$`));
  // Scoped to the page content: the top nav also links to the signed-in user (bob).
  await expect(page.getByRole("main").getByRole("link", { name: bob })).toBeVisible();

  await page.goto(`/${ana}`);
  await page.getByRole("button", { name: "Following" }).click();
  await expect(page.getByRole("button", { name: "Follow" })).toBeVisible();
  await expect(followers).toHaveText("0 followers");

  await page.goto(`/${bob}`);
  await expect(page.getByRole("link", { name: /following/ })).toHaveText("0 following");
});
