import { expect, test } from "@playwright/test";

/**
 * Deployment smoke test (deploy workflow, job verify-web): the published web app loads, reaches the
 * API and shows the expected versions. Runs only against a deployed origin, never in the normal E2E
 * run (playwright.config.ts):
 *   SMOKE_BASE_URL=https://insta.<domain> SMOKE_WEB_VERSION=<short sha> [SMOKE_API_VERSION=<short sha>] \
 *     npx playwright test
 * Retried for up to SMOKE_TIMEOUT_MS (default 3 minutes): a new Pages deployment takes a moment to
 * reach every edge.
 */
const WEB_VERSION = process.env.SMOKE_WEB_VERSION;
const API_VERSION = process.env.SMOKE_API_VERSION;
const TIMEOUT_MS = Number(process.env.SMOKE_TIMEOUT_MS ?? 180_000);

test(
  "status page shows the deployed web version and an operational API",
  { tag: "@smoke" },
  async ({ page }) => {
    expect(WEB_VERSION, "set SMOKE_WEB_VERSION to the expected web version").toBeTruthy();
    test.setTimeout(TIMEOUT_MS + 30_000);

    await expect(async () => {
      await page.goto("/status");
      await expect(page.getByTestId("web-version")).toHaveText(WEB_VERSION!, { timeout: 5_000 });
      await expect(page.getByRole("status")).toHaveText("Operational", { timeout: 15_000 });
      if (API_VERSION) {
        await expect(page.getByTestId("api-version")).toHaveText(API_VERSION, { timeout: 5_000 });
      }
    }).toPass({ timeout: TIMEOUT_MS, intervals: [5_000, 10_000] });
  },
);
