import { randomUUID } from "node:crypto";
import { expect, test, type Page } from "@playwright/test";
import { API, login, signupViaApi } from "./support";

/** The open thread's message list. */
function thread(page: Page, peer: string) {
  return page.getByRole("log", { name: `Messages with ${peer}` });
}

async function sendFromComposer(page: Page, text: string) {
  await page.getByRole("textbox", { name: "Message", exact: true }).fill(text);
  await page.getByRole("button", { name: "Send", exact: true }).click();
}

test("a message request is accepted, answered in real time, seen, and never duplicated", async ({
  browser,
  page: anaPage,
  request,
}) => {
  const suffix = Date.now().toString(36);
  const ana = `ana_${suffix}`;
  const bob = `bob_${suffix}`;
  const anaToken = await signupViaApi(request, ana);
  await signupViaApi(request, bob);
  // Two people at once: a second browser context is a separate session (own storage, own socket).
  const bobContext = await browser.newContext();
  const bobPage = await bobContext.newPage();

  try {
    await login(anaPage, ana);
    await login(bobPage, bob);
    await bobPage.goto("/direct/inbox");
    await expect(bobPage.getByText("No messages yet")).toBeVisible();

    // Ana writes to Bob, who does not follow her.
    await anaPage.goto(`/${bob}`);
    await anaPage.getByRole("button", { name: "Message", exact: true }).click();
    await expect(anaPage).toHaveURL(/\/direct\/t\/\d+$/);
    const conversationId = anaPage.url().split("/").pop()!;
    await sendFromComposer(anaPage, "Hi Bob 👋");
    await expect(thread(anaPage, bob).getByText("Hi Bob 👋")).toBeVisible();

    // It waits in Bob's requests, not his inbox; he accepts and answers.
    const folders = bobPage.getByRole("navigation", { name: "Folders" });
    await expect(folders.getByRole("link", { name: "Requests (1)" })).toBeVisible();
    await expect(bobPage.getByRole("list", { name: "Chats" })).toHaveCount(0);
    await folders.getByRole("link", { name: /^Requests/ }).click();
    await bobPage
      .getByRole("list", { name: "Message requests" })
      .getByRole("link", { name: new RegExp(ana) })
      .click();
    await expect(thread(bobPage, ana).getByText("Hi Bob 👋")).toBeVisible();
    await bobPage.getByRole("button", { name: "Accept", exact: true }).click();
    await expect(bobPage.getByRole("button", { name: "Accept", exact: true })).toHaveCount(0);
    await expect(folders.getByRole("link", { name: "Requests", exact: true })).toBeVisible();
    await expect(
      bobPage.getByRole("list", { name: "Chats" }).getByRole("link", { name: new RegExp(ana) }),
    ).toBeVisible();
    await sendFromComposer(bobPage, "Hey Ana!");

    // Ana sees the reply without reloading: it arrives over the realtime socket.
    await expect(thread(anaPage, bob).getByText("Hey Ana!")).toBeVisible();

    // Bob has the thread open, so Ana's next message is read at once and marked "Seen".
    await sendFromComposer(anaPage, "Did you see this?");
    await expect(thread(bobPage, ana).getByText("Did you see this?")).toBeVisible();
    await expect(thread(anaPage, bob).getByText("Seen", { exact: true })).toBeVisible();

    // A retried send (same clientMessageId) returns the original message instead of a copy.
    const clientMessageId = randomUUID();
    const send = () =>
      request.post(`${API}/api/v1/conversations/${conversationId}/messages`, {
        headers: { Authorization: `Bearer ${anaToken}` },
        data: { clientMessageId, text: "Sent once" },
      });
    const first = await send();
    const retry = await send();
    expect(first.status()).toBe(201);
    expect(retry.status()).toBe(200);
    expect((await retry.json()).id).toBe((await first.json()).id);
    await expect(thread(bobPage, ana).getByText("Sent once")).toHaveCount(1);
    await anaPage.reload();
    await expect(thread(anaPage, bob).getByText("Sent once")).toHaveCount(1);
  } finally {
    await bobContext.close();
  }
});
