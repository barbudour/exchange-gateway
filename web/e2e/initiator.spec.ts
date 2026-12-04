import { createJob, queueRow, setScenario, waitForRow } from "./api";
import { expect } from "@playwright/test";
import { test } from "./fixtures";

test.describe("Инициатор: создание задания", () => {
  test("создаёт задание и видит его в списке со статусом «Выполнено»", async ({ exchange }) => {
    const { page } = exchange;
    await exchange.open("ivan");

    const title = exchange.title("успех");
    await page.getByLabel("Заголовок *").fill(title);
    await page.getByPlaceholder("amount").fill("1000");
    await page.getByPlaceholder("1000").fill("42");
    await page.getByRole("button", { name: "Создать и отправить" }).click();

    await expect(page.locator(".banner.ok")).toContainText("Задание создано");

    const row = page.locator("table.table tbody tr", { hasText: title });
    await expect(row).toHaveCount(1);
    // Заглушка эмулятора отвечает EXECUTED, витрина инициатора — «Выполнено».
    await expect(row.locator(".badge.state-DONE")).toHaveText("Выполнено");

    // Форма очищается после успешной отправки.
    await expect(page.getByLabel("Заголовок *")).toHaveValue("");
  });

  test("показывает конфликт дубликата и ссылку на похожее задание", async ({ exchange }) => {
    const { page } = exchange;
    const title = exchange.title("дубликат");

    await exchange.open("ivan");
    await page.getByLabel("Заголовок *").fill(title);
    const submit = page.getByRole("button", { name: "Создать и отправить" });
    await expect(submit).toBeEnabled();
    await submit.click();
    await expect(page.locator("table.table tbody tr", { hasText: title })).toHaveCount(1);

    // Повтор без подтверждения — сервер отвечает 409.
    await page.getByLabel("Заголовок *").fill(title);
    await page.getByRole("button", { name: "Создать и отправить" }).click();

    const error = page.locator(".banner.error");
    await expect(error).toContainText("похожее задание создано недавно");
    await expect(error.locator(".mono")).toContainText("похожее задание:");

    // Явное подтверждение снимает защиту от дубликата.
    await page.getByRole("checkbox", { name: "Подтверждаю, что это не дубликат" }).check();
    await page.getByRole("button", { name: "Создать и отправить" }).click();
    await expect(page.locator(".banner.ok")).toContainText("Задание создано");
    await expect(page.locator("table.table tbody tr", { hasText: title })).toHaveCount(2);
  });

  test("сообщает про некорректный businessKey", async ({ exchange }) => {
    const { page } = exchange;
    await exchange.open("ivan");

    await page.getByLabel("Заголовок *").fill(exchange.title("кривой ключ"));
    await page.getByLabel("Ключ идемпотентности (UUID, необязательно)").fill("not-a-uuid");
    await page.getByRole("button", { name: "Создать и отправить" }).click();

    await expect(page.locator(".banner.error")).toBeVisible();
    await expect(page.locator(".banner.ok")).toHaveCount(0);
  });

  test("кнопка отправки недоступна без заголовка", async ({ exchange }) => {
    const { page } = exchange;
    await exchange.open("ivan");
    await expect(page.getByRole("button", { name: "Создать и отправить" })).toBeDisabled();
  });
});

test.describe("Инициатор: история задания", () => {
  test("раскрывает историю и попытки отправки", async ({ exchange }) => {
    const { page } = exchange;
    const title = exchange.title("история");
    await createJob(page, { title, businessKey: crypto.randomUUID() });

    await exchange.open("ivan");
    const row = page.locator("table.table tbody tr", { hasText: title });
    await row.getByRole("button", { name: "История" }).click();

    const card = page.locator("section.card", { hasText: "История задания" });
    await expect(card).toBeVisible();
    await expect(card.locator(".timeline li")).not.toHaveCount(0);
    await expect(card.getByText("Попытки отправки")).toBeVisible();
    await expect(card.locator(".plain li").first()).toBeVisible();
    await expect(card.locator(".hint")).toContainText("просмотр от имени ivan");

    await row.getByRole("button", { name: "Скрыть" }).click();
    await expect(card).toHaveCount(0);
  });

  test("ведёт отдельную витрину: объявленное исполнение — «Ждём результат»", async ({
    exchange,
  }) => {
    const { page } = exchange;
    const title = exchange.title("объявлено");
    const businessKey = crypto.randomUUID();
    await setScenario(page, businessKey, "UNAVAILABLE");
    await createJob(page, { title, businessKey });
    await waitForRow(page, businessKey);

    // Заявление оператора не подтверждает исполнение.
    const job = (await queueRow(page, businessKey))!;
    const res = await page.request.post(`/api/operator/jobs/${job.id}/declare`, {
      headers: { "X-User": "ops", Accept: "application/json", "Content-Type": "application/json" },
      data: { reason: "ручная проверка" },
    });
    expect(res.ok()).toBeTruthy();

    await exchange.open("ivan");
    const row = page.locator("table.table tbody tr", { hasText: title });
    await expect(row.locator(".badge.state-AWAITING_RESULT")).toHaveText("Ждём результат");
  });
});

test.describe("Доступ", () => {
  test("без пользователя показывает баннер и 401 в списке", async ({ exchange }) => {
    const { page } = exchange;
    await page.addInitScript((key) => window.localStorage.removeItem(key), "exchange.user");
    await page.goto("/");

    await expect(page.getByText("Пользователь не выбран")).toBeVisible();
    await expect(page.locator(".banner.error")).toContainText(
      "не указан пользователь — выберите демо-пользователя",
    );
  });

  test("инициатор не видит очередь оператора: 403", async ({ exchange }) => {
    const { page } = exchange;
    await exchange.open("ivan");
    await page.getByRole("button", { name: "Оператор" }).click();

    await expect(page.locator(".banner.error").first()).toContainText("нужна роль оператора");
  });

  test("смена роли перезагружает данные страницы", async ({ exchange }) => {
    const { page } = exchange;
    const title = exchange.title("смена роли");
    await createJob(page, { title });

    await exchange.open("ivan");
    await expect(page.locator("table.table tbody tr", { hasText: title })).toHaveCount(1);

    await exchange.switchUser("ops");
    await exchange.switchTab("initiator");
    await expect(page.locator("table.table tbody tr", { hasText: title })).toHaveCount(0);
  });
});
