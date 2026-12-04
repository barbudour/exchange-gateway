import AxeBuilder from "@axe-core/playwright";
import { expect } from "@playwright/test";
import { createJob, waitForRow } from "./api";
import { test } from "./fixtures";

const WCAG = ["wcag2a", "wcag2aa", "wcag21a", "wcag21aa"];

async function expectNoViolations(page: import("@playwright/test").Page, where: string) {
  const results = await new AxeBuilder({ page }).withTags(WCAG).analyze();
  const summary = results.violations.map((v) => `${v.id} (${v.nodes.length}): ${v.help}`);
  expect(summary, `нарушения доступности: ${where}`).toEqual([]);
}

test.describe("Доступность (axe)", () => {
  test("вкладки инициатора и оператора без нарушений WCAG A/AA", async ({ exchange }) => {
    const { page } = exchange;
    const businessKey = crypto.randomUUID();
    await createJob(page, { title: exchange.title("a11y"), businessKey });

    await exchange.open("ivan");
    await expect(page.locator("table.table tbody tr").first()).toBeVisible();
    await expectNoViolations(page, "вкладка инициатора");

    await exchange.switchTab("operator");
    await expect(page.getByRole("heading", { name: "Очередь обмена" })).toBeVisible();
    await expectNoViolations(page, "очередь оператора");

    const created = await waitForRow(page, businessKey, "EXECUTED");
    await exchange.switchUser("ops");
    await page.locator(".controls button", { hasText: "Обновить" }).click();
    const row = page.locator("table.table tbody tr", { hasText: created.title });
    await expect(row).toHaveCount(1);
    await row.getByRole("button", { name: "Открыть" }).click();
    await expect(page.getByRole("heading", { name: "Задание оператора" })).toBeVisible();
    await expectNoViolations(page, "карточка задания");
  });
});
