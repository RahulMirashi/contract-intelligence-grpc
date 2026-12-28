import { test, expect } from "@playwright/test";
import { resolve } from "node:path";
import type { Workspace } from "../src/api";

test("live Gemini extraction through the dashboard", async ({
  page,
  request,
}) => {
  test.skip(
    process.env.DASHBOARD_LIVE_TEST !== "true",
    "Explicit opt-in required for Gemini quota",
  );
  test.setTimeout(180000);
  const workspace = async (): Promise<Workspace> => {
    const response = await request.post("/api/workspace", {
      headers: { "X-Dashboard": "1" },
    });
    expect(response.ok()).toBe(true);
    return response.json();
  };
  const before = await workspace();
  expect(before.storage, "Start PostgreSQL before the dashboard").toBe(true);
  await page.goto("/");
  await page.getByRole("button", { name: "New contract" }).click();
  await page
    .locator("input[type=file]")
    .setInputFiles(resolve("../target/gemini-demo.pdf"));
  // Check the rendered preview without asking Chrome for a cached response body.
  await expect(page.locator(".pages details")).toHaveCount(3);
  const expected = [
    "Partner: Example Music. Valid 1 January 2026 to 2026-12-31.",
    "Blank page",
    "Share: 65.25% in USD, payable monthly.",
  ];
  for (const [i, text] of expected.entries()) {
    await expect(page.locator(`#source-${i + 1} pre`)).toHaveText(text);
  }
  console.log("Verified synthetic PDF preview on pages 1 to 3.");
  if (process.env.DASHBOARD_PREVIEW_ONLY === "true") return;
  expect(
    before.model,
    "Restart the server with GEMINI_API_KEY and the default model",
  ).toBe("gemini-3.5-flash");
  page.once("dialog", async (d) => {
    if (
      d.type() === "confirm" &&
      d.message().startsWith("Send all page text to Gemini")
    )
      await d.accept();
    else await d.dismiss();
  });
  const result = page.waitForResponse((r) => r.url().endsWith("/api/extract"), {
    timeout: 150000,
  });
  await page.getByRole("button", { name: "Extract with Gemini" }).click();
  const response = await result;
  const after = await workspace();
  const row = after.usage?.find(
    (r) =>
      r.model === before.model &&
      !before.usage?.some((old) => old.started_at === r.started_at),
  );
  if (row) console.log("New audit", JSON.stringify(row));
  if (!response.ok())
    throw Error(
      "Dashboard extraction failed. Check the latest AI usage outcome.",
    );
  await expect(
    page.getByRole("heading", { name: "Original evidence" }),
  ).toBeVisible();
  await expect(page.locator(".notice")).toHaveCount(0);
  for (const [label, value] of Object.entries({
    "Partner name": "Example Music",
    "Revenue share (%)": "65.25",
    Currency: "USD",
    "Start date": "2026-01-01",
    "End date": "2026-12-31",
    "Payment frequency": "PAYMENT_FREQUENCY_MONTHLY",
  })) {
    const field =
      label === "Payment frequency"
        ? page.getByRole("combobox", { name: label })
        : page.getByLabel(label, { exact: true });
    await expect(field).toHaveValue(value);
  }
  await expect(page.locator("blockquote")).toHaveCount(6);
  const sources = {
    "Partner name": 1,
    "Start date": 1,
    "End date": 1,
    Currency: 3,
    "Payment frequency": 3,
    "Revenue share": 3,
  };
  for (const [field, number] of Object.entries(sources)) {
    const citation = page.locator("button.citation").filter({
      has: page
        .locator("b")
        .filter({
          hasText: new RegExp(
            "^" + field + " \u00b7 p[.] " + number + "$",
            "i",
          ),
        }),
    });
    const quote = await citation.locator("span").innerText({ timeout: 5000 });
    expect(quote.trim().length).toBeGreaterThan(0);
    await citation.click();
    const highlight = page.locator("#source-" + number + " mark");
    await expect(highlight).toBeVisible();
    await expect(highlight).toHaveText(quote);
  }
  expect(row?.outcome).toBe("VALID");
  expect(row?.total_tokens).toBeGreaterThan(0);
  expect(row?.attempt_count).toBe((row?.retries ?? 0) + 1);
  console.log(
    "PASS six dashboard fields, six source highlights and fresh audit. No contract saved.",
  );
});
