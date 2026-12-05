import { test as base, expect, type Page } from "@playwright/test";

const APP_USER_KEY = "exchange.user";

export type DemoUser = "ivan" | "ops";

export interface Exchange {
  page: Page;
  /** Открывает SPA под указанной ролью. */
  open: (user: DemoUser) => Promise<void>;
  /** Переключает роль через шапку, как это делает пользователь. */
  switchUser: (user: DemoUser) => Promise<void>;
  /** Переключает вкладку приложения через шапку. */
  switchTab: (tab: "initiator" | "operator") => Promise<void>;
  tag: string;
  title: (suffix: string) => string;
}

export const test = base.extend<Exchange>({
  exchange: async ({ page }, use, testInfo) => {
    const tag = `${testInfo.workerIndex}-${testInfo.parallelIndex}-${Date.now().toString(36)}`;
    let seq = 0;

    const open = async (user: DemoUser) => {
      await page.addInitScript(([key, value]) => window.localStorage.setItem(key, value), [
        APP_USER_KEY,
        user,
      ] as const);
      await page.goto("/");
      await expect(page.locator(".topbar .user select")).toHaveValue(user);
    };

    const switchUser = async (user: DemoUser) => {
      await page.locator(".topbar .user select").selectOption(user);
      await expect(page.locator(".topbar .user select")).toHaveValue(user);
    };

    const title = (suffix: string) => {
      seq += 1;
      return `e2e ui ${tag} ${seq} ${suffix}`;
    };

    const switchTab = async (tab: "initiator" | "operator") => {
      await page
        .locator(".topbar .tabs button", {
          hasText: tab === "initiator" ? "Инициатор" : "Оператор",
        })
        .click();
    };

    await use({ page, open, switchUser, switchTab, tag, title });
  },
});
