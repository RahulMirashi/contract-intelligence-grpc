import { test, expect } from "@playwright/test";

test("demo edits stay in memory while validation and payments use Java", async ({
  page,
}) => {
  const requests: string[] = [];
  await page.route("**/api/**", (route) => {
    const path = new URL(route.request().url()).pathname;
    requests.push(path);
    return ["/api/validate", "/api/payment"].includes(path)
      ? route.continue()
      : route.abort();
  });
  const button = (name: string) =>
    page.getByRole("button", { name, exact: true });
  const publicDemo = process.env.DASHBOARD_PUBLIC_DEMO === "true";
  await page.goto(publicDemo ? "/" : "/?demo");
  await expect(page.getByText("Demo workspace")).toBeVisible();
  await expect(page.getByRole("link", { name: "Exit demo" })).toHaveCount(
    publicDemo ? 0 : 1,
  );
  await expect(page.locator(".ring strong")).toHaveText("12");
  await page.getByRole("button", { name: /Aurora Music/ }).click();
  await expect(page.locator("del")).toHaveText(["60.25%", /30 Sept? \d{4}/]);
  await button("Estimate payment").click();
  await page.getByLabel("Eligible revenue").fill("100000");
  await button("Calculate split").click();
  await expect(page.getByText("USD 65250.00")).toBeVisible();
  await button("Overview").click();
  await button("Sample draft").click();
  await expect(page.locator("blockquote")).toHaveCount(6);
  await expect(page.locator("input[type=file]")).toHaveCount(0);
  await page.getByRole("button", { name: /Revenue share .*p. 2/ }).click();
  await expect(page.locator("mark")).toHaveText(
    "Partner share: 65.25% of eligible revenue.",
  );
  await button("Save contract").click();
  await page.getByLabel("Reviewer name").fill("Sample reviewer");
  page.once("dialog", (dialog) => dialog.accept());
  await button("Approve").click();
  await expect(
    page.getByText("Reviewed by Sample reviewer", { exact: false }),
  ).toBeVisible();
  await button("Overview").click();
  await expect(page.locator(".ring strong")).toHaveText("13");
  await page.reload();
  await expect(page.locator(".ring strong")).toHaveText("12");
  await expect(page.getByRole("button", { name: /Kestrel Media/ })).toHaveCount(
    0,
  );
  await page.setViewportSize({ width: 390, height: 844 });
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(390);
  expect(requests).toEqual(["/api/payment", "/api/validate"]);
});
