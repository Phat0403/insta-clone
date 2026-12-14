import { execFileSync } from "node:child_process";
import path from "node:path";
import { expect, test } from "@playwright/test";
import { getPost, login, publishPost, signupViaApi } from "./support";

declare global {
  interface Window {
    /** Sum of layout-shift scores, recorded by the phone test's init script. */
    layoutShift?: number;
  }
}

const COMPOSE_FILE = path.resolve(import.meta.dirname, "../../deploy/compose.dev.yaml");
const fixture = (name: string) => path.join(import.meta.dirname, "fixtures", name);

function compose(...args: string[]) {
  execFileSync("docker", ["compose", "-f", COMPOSE_FILE, "--profile", "app", ...args], {
    stdio: "inherit",
  });
}

test("a new post shows Processing to its author, then the photo without a reload; others only see it published", async ({
  page,
  request,
}) => {
  const ana = `md_${Date.now().toString(36)}`;
  await signupViaApi(request, ana);
  const bobToken = await signupViaApi(request, `${ana}_b`);
  await login(page, ana);

  // With the worker stopped the post stays PROCESSING for as long as the test needs.
  compose("stop", "worker");
  try {
    await page.getByRole("link", { name: "Create" }).first().click();
    await page.getByLabel("Choose photos").setInputFiles(fixture("landscape-2000.jpg"));
    await page.getByRole("button", { name: "Share" }).click();

    await expect(page.getByText("Processing", { exact: true })).toBeVisible();
    const postId = page.url().split("/p/")[1]!;
    expect((await getPost(request, bobToken, postId)).httpStatus).toBe(404);
  } finally {
    compose("up", "-d", "--no-build", "--wait", "worker");
  }

  // The page polls: the photo replaces the indicator once the worker has published the post.
  const photo = page.getByRole("img", { name: `Photo 1 of 1 by ${ana}` });
  await expect(photo).toBeVisible({ timeout: 60_000 });
  await expect(page.getByText("Processing", { exact: true })).toBeHidden();
  const postId = page.url().split("/p/")[1]!;
  expect((await getPost(request, bobToken, postId)).status).toBe("PUBLISHED");
});

test.describe("on a phone", () => {
  test.use({
    viewport: { width: 390, height: 844 },
    deviceScaleFactor: 2,
    isMobile: true,
    hasTouch: true,
  });

  test("the feed loads a variant at most 1080 px wide, never the upload, without layout shift", async ({
    page,
    request,
  }) => {
    const ana = `ph_${Date.now().toString(36)}`;
    const token = await signupViaApi(request, ana);
    const postId = await publishPost(request, token, "Hills", "landscape-2000.jpg");
    const post = await getPost(request, token, postId);
    expect(post.media[0].width).toBe(2000);
    expect(post.media[0].blurhash).toBeTruthy();

    const imageRequests: string[] = [];
    page.on("request", (req) => {
      if (req.resourceType() === "image") {
        imageRequests.push(req.url());
      }
    });
    // Sum of layout shifts not caused by input, from the first paint on (lib.dom has no
    // LayoutShift type, so the entry's fields are checked).
    await page.addInitScript(() => {
      window.layoutShift = 0;
      new PerformanceObserver((list) => {
        for (const entry of list.getEntries()) {
          if (
            "value" in entry &&
            typeof entry.value === "number" &&
            !("hadRecentInput" in entry && entry.hadRecentInput)
          ) {
            window.layoutShift = (window.layoutShift ?? 0) + entry.value;
          }
        }
      }).observe({ type: "layout-shift", buffered: true });
    });
    await login(page, ana);

    const photo = page.getByRole("img", { name: `Photo 1 of 1 by ${ana}` });
    await expect(photo).toBeVisible();
    await expect
      .poll(() => photo.evaluate((img: HTMLImageElement) => img.complete && img.naturalWidth > 0))
      .toBe(true);

    const chosen = await photo.evaluate((img: HTMLImageElement) => img.currentSrc);
    expect(chosen).toMatch(/\/m\/[0-9a-f]{64}\/v1\/w(320|640|1080)\.webp$/);
    expect(imageRequests.filter((url) => url.includes("/originals/"))).toEqual([]);
    expect(imageRequests.filter((url) => url.includes("insta-uploads"))).toEqual([]);
    expect(await page.evaluate(() => window.layoutShift)).toBe(0);
  });
});
