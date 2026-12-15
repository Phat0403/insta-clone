import { expect, test } from "@playwright/test";
import { login, signupViaApi } from "./support";

test("find a user by typing the start of their username and open them with the keyboard", async ({
  page,
  request,
}) => {
  const run = Date.now().toString(36);
  const ana = `e2e_ana_${run}`;
  const viewer = `e2e_viewer_${run}`;
  await signupViaApi(request, ana);
  await signupViaApi(request, `e2e_anb_${run}`);
  await signupViaApi(request, viewer);

  await login(page, viewer);
  const search = page
    .getByRole("navigation", { name: "Main", exact: true })
    .getByRole("button", { name: "Search", exact: true });
  await search.click();
  const box = page.getByRole("region", { name: "Search", exact: true }).getByRole("combobox", {
    name: "Search users",
  });
  await expect(box).toBeFocused();
  await box.fill(`@E2E_ANA_${run}`);

  const option = page.getByRole("option", { name: new RegExp(ana) });
  await expect(option).toBeVisible();
  await expect(page.getByRole("option")).toHaveCount(1);
  await box.press("ArrowDown");
  await expect(option).toHaveAttribute("aria-selected", "true");
  await box.press("Enter");

  await expect(page).toHaveURL(new RegExp(`/${ana}$`));
  await expect(page.getByRole("heading", { name: ana })).toBeVisible();
  // Choosing a result closes the panel; it opens again with an empty box.
  await expect(box).toBeHidden();
  await search.click();
  await expect(box).toHaveValue("");
});
