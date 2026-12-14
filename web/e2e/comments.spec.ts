import { expect, test } from "@playwright/test";
import { login, publishPost, signupViaApi } from "./support";

test("comment on a post, then the post's author removes it", async ({ page, request }) => {
  const suffix = Date.now().toString(36);
  const ana = `ca_${suffix}`;
  const bob = `cb_${suffix}`;
  const postId = await publishPost(request, await signupViaApi(request, ana), "Comment on me");
  await signupViaApi(request, bob);

  await login(page, bob);
  await page.goto(`/p/${postId}`);
  await expect(page.getByTestId("comment-count")).toHaveText("0 comments");
  await page.getByLabel("Add a comment").fill("<b>Great</b> photo!");
  await page.getByRole("button", { name: "Post", exact: true }).click();
  const comments = page.getByRole("list", { name: "Comments" });
  await expect(comments).toContainText("<b>Great</b> photo!");
  await expect(page.getByTestId("comment-count")).toHaveText("1 comment");
  await page.reload();
  await expect(comments).toContainText("<b>Great</b> photo!");

  await page.getByRole("button", { name: "Log out" }).click();
  await login(page, ana);
  await page.goto(`/p/${postId}`);
  await expect(page.getByTestId("comment-count")).toHaveText("1 comment");
  await page.getByRole("button", { name: `Delete comment by ${bob}` }).click();
  await expect(page.getByTestId("comment-count")).toHaveText("0 comments");
  await expect(page.getByRole("list", { name: "Comments" })).toHaveCount(0);
  await page.reload();
  await expect(page.getByTestId("comment-count")).toHaveText("0 comments");
});
