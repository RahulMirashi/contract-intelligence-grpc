import { test, expect } from "@playwright/test";
import { resolve } from "node:path";

test.beforeEach(async ({ page }) => {
  await page.route("**/api/extract", (route) => route.abort());
  await page.goto("/");
  await expect(
    page.getByRole("heading", { name: "Contract status" }),
  ).toBeVisible();
});
test("browser API rejects foreign origins and simple form submissions", async ({
  request,
}) => {
  const foreign = await request.post("/api/workspace", {
    headers: { Origin: "https://example.com", "X-Dashboard": "1" },
  });
  expect(foreign.status()).toBe(403);
  expect((await request.post("/api/workspace")).status()).toBe(403);
});
test("mobile navigation, local preview and sample extraction response", async ({
  page,
}) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.route("**/api/workspace", async (route) => {
    await route.fulfill({
      json: { storage: true, contracts: [], usage: [], model: "simulated" },
    });
  });
  await page.route("**/api/extract", (route) =>
    route.fulfill({
      json: {
        proposedTerms: {
          partnerName: "Example Music",
          currency: "USD",
          paymentFrequency: "PAYMENT_FREQUENCY_MONTHLY",
          revenueShareBps: 6525,
          startDate: "2026-01-01",
          endDate: "2026-12-31",
        },
        evidence: [{ field: "currency", pageNumber: 3, quote: "in USD" }],
        validation: { valid: true, violations: [] },
        model: "simulated",
      },
    }),
  );
  await page.reload();
  await page.getByRole("button", { name: "New contract" }).click();
  await page
    .locator("input[type=file]")
    .setInputFiles(resolve("../target/gemini-demo.pdf"));
  await expect(
    page.getByText("Partner: Example Music.", { exact: false }),
  ).toBeVisible();
  await expect(page.getByText("Page 3", { exact: true })).toBeVisible();
  page.once("dialog", (d) => d.accept());
  await page.getByText("Extract with Gemini").click();
  await expect(page.getByLabel("Revenue share")).toHaveValue("65.25");
  await expect(page.getByText("Currency · p. 3")).toBeVisible();
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(390);
  page.once("dialog", (d) => d.accept());
  await page.getByRole("navigation").getByText("AI usage").click();
  await page.getByLabel("Usage source").selectOption("test");
  await expect(
    page.getByRole("heading", { name: "Extraction history" }),
  ).toBeVisible();
});
test("creates a synthetic contract, records a decision, revises and estimates", async ({
  page,
}) => {
  test.skip(
    process.env.DASHBOARD_DB_TEST !== "true",
    "Opt in to synthetic database writes",
  );
  const name = "Studio Demo " + Date.now().toString(36).toUpperCase();
  const button = (name: string) =>
    page.getByRole("button", { name, exact: true });
  await button("New contract").click();
  await page.getByLabel("Partner name").fill(name);
  await page.getByLabel("Revenue share").fill("65.25");
  await page.getByLabel("Currency").fill("usd");
  await page.getByLabel("Start date").fill("2026-01-01");
  await page.getByLabel("End date").fill("2026-12-31");
  await page.getByLabel("Payment frequency").selectOption({ label: "Monthly" });
  await button("Save contract").click();
  await expect(page.getByRole("heading", { name })).toBeVisible();
  await page.getByLabel("Reviewer name").fill("Synthetic reviewer");
  page.once("dialog", (d) => d.accept());
  await button("Approve").click();
  await expect(
    page.getByText("Reviewed by Synthetic reviewer", { exact: false }),
  ).toBeVisible();
  await button("Revise").click();
  await page.getByLabel("Revenue share").fill("70");
  await button("Save new version").click();
  await expect(page.getByLabel("Choose a version")).toHaveValue("2");
  await page.getByLabel("Choose a version").selectOption("1");
  await expect(page.getByText("65.25%", { exact: true })).toBeVisible();
  await button("All contracts").click();
  await page.getByLabel("Search contracts").fill(name);
  await expect(page.getByRole("row")).toHaveCount(2);
  await expect(page.getByText("Pending", { exact: true }).last()).toBeVisible();
  await button("Payments").click();
  const id = await page
    .getByRole("combobox", { name: "Contract", exact: true })
    .locator("option")
    .filter({ hasText: name })
    .getAttribute("value");
  await page
    .getByRole("combobox", { name: "Contract", exact: true })
    .selectOption(id!);
  await page.getByLabel("Eligible revenue").fill("100.00");
  await button("Calculate split").click();
  await expect(page.getByText("USD 70.00")).toBeVisible();
  await expect(page.getByText("USD 30.00")).toBeVisible();
});
