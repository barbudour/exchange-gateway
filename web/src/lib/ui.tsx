import { useEffect, useState } from "react";
import { describeFailure, getCreds } from "../api/client";

export function useUserSync(reload: () => void): string {
  const [user, setUser] = useState(getCreds().user);
  useEffect(() => {
    let last = getCreds().user;
    const id = window.setInterval(() => {
      const now = getCreds().user;
      if (now !== last) {
        last = now;
        setUser(now);
        reload();
      }
    }, 300);
    return () => window.clearInterval(id);
  }, [reload]);
  return user;
}

export function StateBadge({ state }: { state: string }) {
  const label: Record<string, string> = {
    SENDING: "Отправляется",
    DONE: "Выполнено",
    NEEDS_ACTION: "Требуется действие",
    FAILED: "Ошибка",
    AWAITING_RESULT: "Ждём результат",
    ACCEPTED: "Принято",
    IN_PROCESS: "В работе",
    EXECUTED: "Исполнено",
    DECLARED_BY_OPERATOR: "Объявлено оператором",
    ACTION_REQUIRED: "Нужно исправить",
    PERMANENT_ERROR: "Постоянная ошибка",
  };
  return <span className={`badge state-${state}`}>{label[state] ?? state}</span>;
}

export function useAction() {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [note, setNote] = useState<string | null>(null);
  const [failure, setFailure] = useState<unknown>(null);

  async function run<T>(fn: () => Promise<T>, okText: string): Promise<T | null> {
    setBusy(true);
    setError(null);
    setNote(null);
    setFailure(null);
    try {
      const res = await fn();
      setNote(okText);
      return res;
    } catch (e) {
      setError(describeFailure(e));
      setFailure(e);
      return null;
    } finally {
      setBusy(false);
    }
  }

  return { busy, error, note, failure, run, setError, setNote };
}
