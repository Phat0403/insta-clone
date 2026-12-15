import { defineConfig, devices } from "@playwright/test";

/**
 * E2E runs the web dev server against the real API from the compose `app` profile:
 *   docker compose -f ../deploy/compose.dev.yaml --profile app up -d --build
 * With SMOKE_BASE_URL set, only the deployment smoke tests (tag @smoke, e2e/smoke.spec.ts) run,
 * against that deployed origin and without a local server; otherwise they are excluded.
 */
const SMOKE_BASE_URL = process.env.SMOKE_BASE_URL;

export default defineConfig({
  testDir: "./e2e",
  // Tests stop and start shared containers, so they must not run in parallel.
  workers: 1,
  fullyParallel: false,
  forbidOnly: !!process.env.CI,
  timeout: 90_000,
  reporter: process.env.CI ? [["list"], ["html", { open: "never" }]] : "list",
  ...(SMOKE_BASE_URL ? { grep: /@smoke/ } : { grepInvert: /@smoke/ }),
  use: {
    baseURL: SMOKE_BASE_URL ?? "http://localhost:5173",
    trace: "retain-on-failure",
    screenshot: "only-on-failure",
  },
  projects: [{ name: "chromium", use: { ...devices["Desktop Chrome"] } }],
  // CI tests the production build; port 5173 is the origin the API allows by default (CORS).
  webServer: SMOKE_BASE_URL
    ? undefined
    : {
        command: process.env.CI
          ? "npm run build && npm run preview -- --port 5173 --strictPort"
          : "npm run dev",
        url: "http://localhost:5173",
        reuseExistingServer: !process.env.CI,
        timeout: 120_000,
      },
});
