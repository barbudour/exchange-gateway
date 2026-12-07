import { expect, type APIRequestContext, type Page } from "@playwright/test";
import { request as playwrightRequest } from "@playwright/test";

export interface CreatedJob {
  id: string;
  title: string;
}

const OPS = { "X-User": "ops", Accept: "application/json" };
const IVAN = { "X-User": "ivan", Accept: "application/json" };

export async function makeApi(): Promise<APIRequestContext> {
  return playwrightRequest.newContext({
    baseURL: process.env.E2E_BASE_URL ?? "http://localhost:8080",
  });
}

export async function createJob(
  page: Page,
  body: {
    title: string;
    businessKey?: string;
    payload?: Record<string, string>;
    confirmDuplicate?: boolean;
  },
): Promise<CreatedJob> {
  const res = await page.request.post("/api/initiator/jobs", {
    headers: { ...IVAN, "Content-Type": "application/json" },
    data: { payload: {}, ...body },
  });
  expect(res.ok(), `создание задания ${body.title}: ${res.status()}`).toBeTruthy();
  return (await res.json()) as CreatedJob;
}

const EMULATOR = process.env.E2E_EMULATOR_URL ?? "http://localhost:8081";

export async function setScenario(page: Page, businessKey: string, mode: string): Promise<void> {
  const res = await page.request.post(`${EMULATOR}/scenarios`, {
    headers: { "Content-Type": "application/json" },
    data: { businessKey, mode },
  });
  expect(res.ok(), `сценарий ${mode} для ${businessKey}: ${res.status()}`).toBeTruthy();
}

export async function queueRow(
  page: Page,
  businessKey: string,
): Promise<{ id: string; internalState: string; initiatorView: string; title: string } | null> {
  const res = await page.request.get("/api/operator/jobs", { headers: OPS });
  expect(res.ok()).toBeTruthy();
  const rows = (await res.json()) as Array<{
    id: string;
    businessKey: string;
    internalState: string;
    initiatorView: string;
    title: string;
  }>;
  return rows.find((r) => r.businessKey === businessKey) ?? null;
}

export async function waitForRow(page: Page, businessKey: string, state?: string) {
  let last: Awaited<ReturnType<typeof queueRow>> = null;
  await expect
    .poll(
      async () => {
        last = await queueRow(page, businessKey);
        if (!last) return null;
        if (!state) return last.id;
        return last.internalState === state ? state : null;
      },
      { timeout: 15_000, message: `задание ${businessKey} не дошло до ${state ?? "очереди"}` },
    )
    .not.toBeNull();
  return last!;
}
