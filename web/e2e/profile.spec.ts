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
  await expect(page.getByRole("navigation", { name: "Main", exact: true })).toBeVisible();
}

test("edit my profile and see it as another user", async ({ browser, request }) => {
  const suffix = Date.now().toString(36);
  const ana = `ana_${suffix}`;
  const bob = `bob_${suffix}`;
  await signupViaApi(request, ana);
  await signupViaApi(request, bob);

  const anaPage = await (await browser.newContext()).newPage();
  await login(anaPage, ana);
  await anaPage.getByRole("navigation", { name: "Main" }).getByRole("link", { name: ana }).click();
  await anaPage.getByRole("link", { name: "Edit profile" }).click();
  await anaPage.getByLabel("Name").fill("Ana Nguyen");
  await anaPage.getByLabel("Bio").fill("Photographer in Saigon\nCoffee first");
  await anaPage.getByRole("button", { name: "Save" }).click();

  await expect(anaPage).toHaveURL(new RegExp(`/${ana}$`));
  await expect(anaPage.getByTestId("display-name")).toHaveText("Ana Nguyen");
  await expect(anaPage.getByTestId("bio")).toHaveText("Photographer in Saigon\nCoffee first");

  const bobPage = await (await browser.newContext()).newPage();
  await login(bobPage, bob);
  await bobPage.goto(`/${ana.toUpperCase()}`);
  await expect(bobPage.getByRole("heading", { name: ana })).toBeVisible();
  await expect(bobPage.getByTestId("display-name")).toHaveText("Ana Nguyen");
  await expect(bobPage.getByTestId("bio")).toHaveText("Photographer in Saigon\nCoffee first");
  await expect(bobPage.getByRole("link", { name: "Edit profile" })).toHaveCount(0);

  await bobPage.goto("/nobody_here_" + suffix);
  await expect(bobPage.getByText("Sorry, this page isn't available.")).toBeVisible();
});
