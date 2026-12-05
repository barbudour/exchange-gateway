import { createJob, queueRow, setScenario, waitForRow } from "./api";
import { expect } from "@playwright/test";
import { test } from "./fixtures";

test.describe("Оператор: очередь обмена", () => {
  test("показывает задание и детали, фильтр по состоянию работает", async ({ exchange }) => {
    const { page } = exchange;
    const title = exchange.title("очередь");
    const businessKey = crypto.randomUUID();
    const created = await createJob(page, { title, businessKey });
    await waitForRow(page, businessKey, "EXECUTED");

    await exchange.open("ops");
    await exchange.switchTab("operator");
    await expect(page.getByRole("heading", { name: "Очередь обмена" })).toBeVisible();

    // Явные границы: соседние тайтлы — тоже префиксы (`… очередь`, `… очередь 2`),
    // поэтому строку ищем по полному businessKey, а не по подстроке заголовка.
    const queue = page
      .locator("table.table", { has: page.getByRole("columnheader", { name: "businessKey" }) })
      .first();
    const row = queue.locator("tbody tr").filter({ hasText: businessKey });
    await expect(row).toHaveCount(1);
    await expect(row.locator("td").nth(2).locator("span.badge")).toHaveText("Исполнено");
    await expect(row.locator("td").nth(3).locator("span.badge")).toHaveText("Выполнено");

    await row.getByRole("button", { name: "Открыть" }).click();
    const card = page.locator("section.card", { hasText: "Задание оператора" });
    await expect(card).toBeVisible();
    await expect(card.locator("dl.kv dd.mono")).toHaveText(businessKey);
    await expect(card.locator("table.compact tbody tr").first()).toBeVisible();
    await expect(card.getByText("Результат подтверждён")).toBeVisible();
    await expect(card.locator(".timeline li")).not.toHaveCount(0);

    // Фильтр по состоянию отсекает задания в других состояниях. Ждём «Заданий нет.»:
    // таблица на время перезагрузки исчезает, и нулевая проверка проходила бы
    // ещё до ответа сервера.
    await page.locator(".controls select").selectOption("PERMANENT_ERROR");
    await expect(page.getByText("Заданий нет.")).toBeVisible();
    await page.locator(".controls select").selectOption("");
    await expect(row).toHaveCount(1);
    await expect(queue.locator("tbody tr", { hasText: title })).toHaveCount(1);

    expect(created.id).toBeTruthy();
  });

  test("сверка с эмулятором возвращает JSON", async ({ exchange }) => {
    const { page } = exchange;
    const title = exchange.title("сверка");
    const businessKey = crypto.randomUUID();
    await createJob(page, { title, businessKey });
    await waitForRow(page, businessKey, "EXECUTED");

    await exchange.open("ops");
    await exchange.switchTab("operator");
    const row = page.locator("table.table tbody tr", { hasText: title });
    await row.getByRole("button", { name: "Открыть" }).click();

    const card = page.locator("section.card", { hasText: "Задание оператора" });
    await card.getByRole("button", { name: "Сверить с эмулятором" }).click();
    await expect(card.getByRole("heading", { name: "Результат сверки" })).toBeVisible();
    await expect(card.locator("pre.pre")).toContainText("{");
  });
});

test.describe("Оператор: исправление содержания", () => {
  test("правка отклонённого по содержанию задания возвращает его в работу", async ({
    exchange,
  }) => {
    const { page } = exchange;
    const businessKey = crypto.randomUUID();
    await setScenario(page, businessKey, "CONTENT_REJECT");
    const title = exchange.title("правка");
    await createJob(page, { title, businessKey });
    await waitForRow(page, businessKey, "ACTION_REQUIRED");

    await exchange.open("ops");
    await exchange.switchTab("operator");
    const row = page.locator("table.table tbody tr", { hasText: title });
    await row.getByRole("button", { name: "Открыть" }).click();

    const card = page.locator("section.card", { hasText: "Задание оператора" });
    await expect(card.locator(".badge.state-ACTION_REQUIRED").first()).toHaveText(
      "Нужно исправить",
    );

    // Меняем сценарий: исправленное задание должно пройти.
    await setScenario(page, businessKey, "NORMAL");

    const fixedTitle = `${title} исправлено`;
    await card.getByPlaceholder("Новый заголовок").fill(fixedTitle);
    await card.getByPlaceholder("поле").fill("amount");
    await card.getByPlaceholder("значение").fill("777");
    await card.getByRole("button", { name: "Сохранить и вернуть в работу" }).click();

    await expect(card.locator(".banner.ok")).toContainText("Содержание исправлено");
    await expect(card.locator("dl.kv dd").first()).toHaveText(fixedTitle);

    // Ключ идемпотентности не меняется после правки.
    await expect(card.locator("dl.kv dd.mono")).toHaveText(businessKey);
    expect((await queueRow(page, businessKey))?.title).toBe(fixedTitle);
  });
});

test.describe("Оператор: объявленное исполнение", () => {
  test("объявляет выполнение после неудачной отправки", async ({ exchange }) => {
    const { page } = exchange;
    const businessKey = crypto.randomUUID();
    await setScenario(page, businessKey, "UNAVAILABLE");
    const title = exchange.title("объявление");
    await createJob(page, { title, businessKey });
    const row = await waitForRow(page, businessKey);

    await exchange.open("ops");
    await exchange.switchTab("operator");
    const uiRow = page.locator("table.table tbody tr", { hasText: title });
    await uiRow.getByRole("button", { name: "Открыть" }).click();

    const card = page.locator("section.card", { hasText: "Задание оператора" });
    await expect(card.locator("table.compact tbody tr").first()).toContainText("TEMPORARY");

    // Пока нет временной ошибки кнопка объявления недоступна.
    await expect(card.getByRole("button", { name: "Объявить выполненным" })).toBeEnabled();
    await card
      .getByPlaceholder("Причина / комментарий")
      .fill("эмулятор недоступен, проверилено вручную");
    await card.getByRole("button", { name: "Объявить выполненным" }).click();

    await expect(card.locator(".banner.ok")).toContainText("Исполнение объявлено");
    await expect(card.locator(".badge.state-DECLARED_BY_OPERATOR").first()).toHaveText(
      "Объявлено оператором",
    );
    // Витрина инициатора не подтверждает результат.
    await expect(card.locator(".badge.state-AWAITING_RESULT").first()).toHaveText("Ждём результат");
    await expect(card.locator("li", { hasText: "проверилено вручную" })).toBeVisible();
    expect(row.internalState).toBeTruthy();
  });
});

test.describe("Оператор: повторная отправка", () => {
  test("повторная отправка восстанавливает задание после сбоя", async ({ exchange }) => {
    const { page } = exchange;
    const businessKey = crypto.randomUUID();
    await setScenario(page, businessKey, "UNAVAILABLE");
    const title = exchange.title("retry");
    await createJob(page, { title, businessKey });
    await waitForRow(page, businessKey);

    await exchange.open("ops");
    await exchange.switchTab("operator");
    const uiRow = page.locator("table.table tbody tr", { hasText: title });
    await uiRow.getByRole("button", { name: "Открыть" }).click();

    const card = page.locator("section.card", { hasText: "Задание оператора" });
    await expect(card.locator("table.compact tbody tr").first()).toContainText("TEMPORARY");

    await setScenario(page, businessKey, "NORMAL");
    await card.getByRole("button", { name: "Повторить отправку" }).click();

    await expect(card.locator(".banner.ok")).toContainText("Повторная отправка выполнена");
    await expect(card.locator(".badge.state-DONE").first()).toHaveText("Выполнено");
  });
});

test.describe("Оператор: расхождения и отчёт", () => {
  test("панель расхождений и отчёт загружаются без ошибок", async ({ exchange }) => {
    const { page } = exchange;
    await exchange.open("ops");
    await exchange.switchTab("operator");

    const div = page.locator("section.card", { hasText: "Расхождения" });
    await expect(div).toBeVisible();
    await expect(div.locator("h2")).toHaveText(/Расхождения( \(\d+\))?/);
    await expect(div.locator(".banner.error")).toHaveCount(0);

    const rep = page.locator("section.card", { hasText: "Отчёт по подтверждённому исполнению" });
    await expect(rep).toBeVisible();
    await expect(rep.getByText("Объявлено, но не подтверждено")).toBeVisible();
    await expect(rep.locator(".banner.error")).toHaveCount(0);
    await rep.getByRole("button", { name: "Обновить" }).click();
    await expect(rep.locator(".banner.error")).toHaveCount(0);
  });
});
