import { ApiFailure, type ApiError } from "./types";

export interface Creds {
  user: string;
}

let current: Creds = { user: localStorage.getItem("exchange.user") ?? "" };

export function getCreds(): Creds {
  return current;
}

export function setUser(user: string): void {
  current = { ...current, user };
  if (user) {
    localStorage.setItem("exchange.user", user);
  } else {
    localStorage.removeItem("exchange.user");
  }
}

async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers);
  headers.set("Accept", "application/json");
  if (init.body) {
    headers.set("Content-Type", "application/json");
  }
  if (current.user) {
    headers.set("X-User", current.user);
  }
  const res = await fetch(path, { ...init, headers });
  const text = await res.text();
  let parsed: unknown = null;
  if (text) {
    try {
      parsed = JSON.parse(text);
    } catch {
      parsed = null;
    }
  }
  if (!res.ok) {
    const body = parsed as ApiError | null;
    throw new ApiFailure(
      res.status,
      body,
      body?.error ?? `HTTP ${res.status}`,
    );
  }
  return parsed as T;
}

export const DUPLICATE_MESSAGE = "похожее задание создано недавно";

/** Достаёт id похожего задания из ответа 409 (или null, если его нет). */
export function duplicateSource(e: unknown): string | null {
  if (e instanceof ApiFailure && e.status === 409 && e.body?.similarJobId) {
    return e.body.similarJobId;
  }
  return null;
}

export function describeFailure(e: unknown): string {
  if (e instanceof ApiFailure) {
    if (e.status === 401) {
      return "не указан пользователь — выберите демо-пользователя";
    }
    if (e.status === 403) {
      return e.body?.error ?? "нет прав для этой роли";
    }
    if (e.status === 404) {
      return "задание не найдено";
    }
    if (e.status === 409 || e.status === 400) {
      return e.body?.error ?? `HTTP ${e.status}`;
    }
    return `${e.body?.error ?? "ошибка"} (HTTP ${e.status})`;
  }
  if (e instanceof Error) {
    return e.message;
  }
  return String(e);
}

export const api = {
  // Инициатор
  listInitiatorJobs: () => request<import("./types").JobView[]>("/api/initiator/jobs"),
  getInitiatorJob: (id: string) => request<import("./types").JobView>(`/api/initiator/jobs/${id}`),
  getHistory: (id: string) =>
    request<import("./types").JobHistory>(`/api/initiator/jobs/${id}/history`),
  createJob: (body: import("./types").CreateJobRequest) =>
    request<import("./types").JobView>("/api/initiator/jobs", {
      method: "POST",
      body: JSON.stringify(body),
    }),

  // Оператор
  operatorQueue: (state?: string) =>
    request<import("./types").QueueRow[]>(
      `/api/operator/jobs${state ? `?state=${encodeURIComponent(state)}` : ""}`,
    ),
  operatorJob: (id: string) =>
    request<import("./types").JobDetail>(`/api/operator/jobs/${id}`),
  retry: (id: string) =>
    request<{ outcome: string }>(`/api/operator/jobs/${id}/retry`, { method: "POST" }),
  declare: (id: string, reason: string) =>
    request<{ internalState: string; declarations: number }>(
      `/api/operator/jobs/${id}/declare`,
      { method: "POST", body: JSON.stringify({ reason }) },
    ),
  editContent: (id: string, title: string, payload: Record<string, string>) =>
    request<{ internalState: string; initiatorView: string; title: string }>(
      `/api/operator/jobs/${id}/content`,
      { method: "POST", body: JSON.stringify({ title, payload }) },
    ),
  reconcile: (id: string) =>
    request<import("./types").ReconcileResponse>(`/api/operator/jobs/${id}/reconcile`),
  divergences: () =>
    request<import("./types").DivergencesResponse>("/api/operator/divergences"),
  report: () => request<import("./types").ReportResponse>("/api/operator/report"),
};
