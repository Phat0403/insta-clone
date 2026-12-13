import { execFileSync } from "node:child_process";
import path from "node:path";
import { setTimeout as sleep } from "node:timers/promises";
import { expect, test } from "@playwright/test";

const COMPOSE_FILE = path.resolve(import.meta.dirname, "../../deploy/compose.dev.yaml");
const API_HEALTH = "http://localhost:8080/api/v1/health";
const EXPECTED_API_VERSION = process.env.E2E_API_VERSION ?? "dev";

function compose(...args: string[]) {
  execFileSync("docker", ["compose", "-f", COMPOSE_FILE, "--profile", "app", ...args], {
    stdio: "inherit",
  });
}

async function waitForApiUp(timeoutMs = 60_000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      if ((await fetch(API_HEALTH)).status === 200) return;
    } catch {
      // not up yet
    }
    await sleep(1_000);
  }
  throw new Error(`API did not become healthy within ${timeoutMs} ms`);
}

test.beforeAll(async () => {
  await waitForApiUp();
});

test("shows the API as operational with its version", async ({ page }) => {
  await page.goto("/");

  await expect(page.getByRole("status")).toHaveText("Operational!", { timeout: 5_000 });
  await expect(page.getByTestId("api-version")).toHaveText(EXPECTED_API_VERSION);
  await expect(page.getByTestId("web-version")).not.toBeEmpty();
});

test("shows the API as unavailable when it stops, then recovers", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByRole("status")).toHaveText("Operational");

  compose("stop", "api");
  try {
    await expect(page.getByRole("status")).toHaveText("Unavailable", { timeout: 30_000 });
  } finally {
    compose("start", "api");
    await waitForApiUp();
  }

  await expect(page.getByRole("status")).toHaveText("Operational", { timeout: 30_000 });
});
