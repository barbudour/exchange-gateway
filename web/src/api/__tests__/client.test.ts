import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { api, describeFailure, duplicateSource, getCreds, setUser } from "../client";
import { ApiFailure, type ApiError } from "../types";

type FetchArgs = [path: string, init: RequestInit];

function mockFetch(body: string, status = 200) {
  const fn = vi.fn((..._args: FetchArgs) =>
    Promise.resolve({
      ok: status >= 200 && status < 300,
      status,
      text: () => Promise.resolve(body),
    }),
  );
  vi.stubGlobal("fetch", fn);
  return fn;
}

function lastCall(fn: ReturnType<typeof mockFetch>): FetchArgs {
  const calls = fn.mock.calls;
  const last = calls[calls.length - 1];
  if (!last) throw new Error("fetch не вызывался");
  return last as FetchArgs;
}

beforeEach(() => {
  localStorage.clear();
  setUser("");
});

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("creds", () => {
  it("без пользователя X-User не отправляется", async () => {
    const fn = mockFetch("{}");
    await api.report();
    const headers = new Headers(lastCall(fn)[1].headers);
    expect(headers.has("X-User")).toBe(false);
    expect(headers.get("Accept")).toBe("application/json");
    expect(headers.has("Content-Type")).toBe(false);
  });

  it("setUser сохраняет имя в сторе и отправляет X-User", async () => {
    setUser("ivan");
    expect(getCreds().user).toBe("ivan");
    expect(localStorage.getItem("exchange.user")).toBe("ivan");
    const fn = mockFetch("[]");
    await api.operatorQueue();
    expect(new Headers(lastCall(fn)[1].headers).get("X-User")).toBe("ivan");
  });

  it("сброс пользователя чистит стор", () => {
    setUser("ops");
    setUser("");
    expect(localStorage.getItem("exchange.user")).toBeNull();
    expect(getCreds().user).toBe("");
  });

  it("при смене пользователя остальные поля креденшелов сохраняются", () => {
    setUser("ivan");
    setUser("ops");
    expect(getCreds()).toEqual({ user: "ops" });
  });
});

describe("request", () => {
  it("разбирает JSON-ответ и возвращает тело", async () => {
    mockFetch(JSON.stringify({ count: 0 }));
    await expect(api.divergences()).resolves.toEqual({ count: 0 });
  });

  it("пустое тело превращается в null", async () => {
    mockFetch("");
    await expect(api.report()).resolves.toBeNull();
  });

  it("не-JSON тело превращается в null", async () => {
    mockFetch("not json");
    await expect(api.report()).resolves.toBeNull();
  });

  it("POST с телом ставит Content-Type и сериализует тело", async () => {
    const fn = mockFetch(JSON.stringify({ id: "1" }));
    await api.createJob({ title: "t" });
    const [, init] = lastCall(fn);
    expect(init.method).toBe("POST");
    expect(new Headers(init.headers).get("Content-Type")).toBe("application/json");
    expect(JSON.parse(String(init.body))).toEqual({ title: "t" });
  });

  it("кодирует состояние в query строки очереди", async () => {
    const fn = mockFetch("[]");
    await api.operatorQueue("IN PROCESS");
    expect(lastCall(fn)[0]).toBe("/api/operator/jobs?state=IN%20PROCESS");
  });

  it("без состояния query не добавляется", async () => {
    const fn = mockFetch("[]");
    await api.operatorQueue();
    expect(lastCall(fn)[0]).toBe("/api/operator/jobs");
  });

  it("подставляет id задания в путь", async () => {
    const fn = mockFetch("{}");
    await api.retry("abc");
    expect(lastCall(fn)[0]).toBe("/api/operator/jobs/abc/retry");
    expect(lastCall(fn)[1].method).toBe("POST");
  });

  it("ошибка HTTP поднимает ApiFailure с телом и текстом из error", async () => {
    mockFetch(JSON.stringify({ error: "нет прав" }), 403);
    const err = await api.report().catch((e: unknown) => e);
    expect(err).toBeInstanceOf(ApiFailure);
    const failure = err as ApiFailure;
    expect(failure.status).toBe(403);
    expect(failure.body).toEqual({ error: "нет прав" });
    expect(failure.message).toBe("нет прав");
  });

  it("ошибка без тела даёт текст HTTP-статуса", async () => {
    mockFetch("", 500);
    const err = (await api.report().catch((e: unknown) => e)) as ApiFailure;
    expect(err.message).toBe("HTTP 500");
    expect(err.body).toBeNull();
  });
});

describe("duplicateSource", () => {
  it("достаёт id похожего задания из 409", () => {
    const e = new ApiFailure(409, { error: "дубль", similarJobId: "job-7" }, "дубль");
    expect(duplicateSource(e)).toBe("job-7");
  });

  it("возвращает null без similarJobId", () => {
    expect(duplicateSource(new ApiFailure(409, { error: "дубль" }, "дубль"))).toBeNull();
  });

  it("возвращает null для другого статуса", () => {
    expect(duplicateSource(new ApiFailure(400, { error: "x", similarJobId: "j" }, "x"))).toBeNull();
  });

  it("возвращает null для посторонней ошибки", () => {
    expect(duplicateSource(new Error("x"))).toBeNull();
  });
});

describe("describeFailure", () => {
  const cases: Array<[number, ApiError | null, string]> = [
    [401, { error: "ignored" }, "не указан пользователь — выберите демо-пользователя"],
    [403, { error: "нет прав" }, "нет прав"],
    [404, { error: "ignored" }, "задание не найдено"],
    [409, null, "HTTP 409"],
    [400, null, "HTTP 400"],
    [418, null, "ошибка (HTTP 418)"],
  ];

  it.each(cases)("статус %i даёт ожидаемый текст", (status, body, expected) => {
    expect(describeFailure(new ApiFailure(status, body, "raw"))).toBe(expected);
  });

  it("для 409 берёт текст из тела", () => {
    expect(describeFailure(new ApiFailure(409, { error: "дубль" }, "raw"))).toBe("дубль");
  });

  it("для прочих статусов берёт текст из тела", () => {
    expect(describeFailure(new ApiFailure(418, { error: "чайник" }, "raw"))).toBe(
      "чайник (HTTP 418)",
    );
  });

  it("для обычной ошибки возвращает message", () => {
    expect(describeFailure(new Error("сеть легла"))).toBe("сеть легла");
  });

  it("для не-ошибки приводит к строке", () => {
    expect(describeFailure("просто строкa")).toBe("просто строкa");
    expect(describeFailure(7)).toBe("7");
  });
});
