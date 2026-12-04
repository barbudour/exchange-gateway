import { useState } from "react";
import { api, duplicateSource } from "../api/client";
import { useAsync } from "../lib/useAsync";
import { StateBadge, useAction, useUserSync } from "../lib/ui";
import type { JobView } from "../api/types";

export function InitiatorPage() {
  const [selected, setSelected] = useState<string | null>(null);
  const list = useAsync<JobView[]>(() => api.listInitiatorJobs());
  const user = useUserSync(list.reload);

  return (
    <section className="page">
      <header className="page-head">
        <h1>Мои задания</h1>
        <button type="button" className="btn" onClick={list.reload} disabled={list.loading}>
          Обновить
        </button>
      </header>

      <CreateForm onCreated={list.reload} />

      {list.error && <div className="banner error">{list.error}</div>}
      {list.loading && <div className="muted">Загрузка…</div>}

      {list.data && list.data.length === 0 && (
        <div className="muted">Заданий нет. Создайте первое.</div>
      )}

      {list.data && list.data.length > 0 && (
        <table className="table">
          <thead>
            <tr>
              <th>Задание</th>
              <th>Статус</th>
              <th>Создано</th>
              <th />
            </tr>
          </thead>
          <tbody>
            {list.data.map((j) => (
              <tr key={j.id} className={selected === j.id ? "row active" : "row"}>
                <td>{j.title}</td>
                <td>
                  <StateBadge state={j.view} />
                  {j.view === "DONE" && !j.resultConfirmed && (
                    <span className="hint"> (ожидается подтверждение)</span>
                  )}
                </td>
                <td className="mono">{fmt(j.createdAt)}</td>
                <td>
                  <button
                    type="button"
                    className="link"
                    onClick={() => setSelected(selected === j.id ? null : j.id)}
                  >
                    {selected === j.id ? "Скрыть" : "История"}
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}

      {selected && <HistoryPanel id={selected} key={selected} user={user} />}
    </section>
  );
}

function HistoryPanel({ id, user }: { id: string; user: string }) {
  const h = useAsync(() => api.getHistory(id));

  return (
    <section className="card">
      <h2>История задания</h2>
      {h.error && <div className="banner error">{h.error}</div>}
      {h.loading && <div className="muted">Загрузка…</div>}
      {h.data && h.data.history.length === 0 && <div className="muted">История пуста.</div>}
      {h.data && (
        <>
          <ol className="timeline">
            {h.data.history.map((row, i) => (
              <li key={`${row.at}-${i}`}>
                <span className="mono">{fmt(row.at)}</span> — {row.text}
              </li>
            ))}
          </ol>
          <h3>Попытки отправки</h3>
          {h.data.attempts.length === 0 ? (
            <div className="muted">Попыток пока нет.</div>
          ) : (
            <ul className="plain">
              {h.data.attempts.map((a, i) => (
                <li key={`${a.at}-${i}`}>
                  <span className="mono">{fmt(a.at)}</span> — {a.state}
                </li>
              ))}
            </ul>
          )}
        </>
      )}
      <button type="button" className="btn subtle" onClick={h.reload}>
        Обновить историю
      </button>
      <span className="hint"> просмотр от имени {user || "—"}</span>
    </section>
  );
}

function CreateForm({ onCreated }: { onCreated: () => void }) {
  const [title, setTitle] = useState("");
  const [businessKey, setBusinessKey] = useState("");
  const [key, setKey] = useState("");
  const [value, setValue] = useState("");
  const [confirmDuplicate, setConfirmDuplicate] = useState(false);
  const [similar, setSimilar] = useState<string | null>(null);
  const act = useAction();


  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setSimilar(null);
    act.setError(null);
    const payload: Record<string, string> = {};
    if (key.trim()) {
      payload[key.trim()] = value;
    }
    let dup: string | null = null;
    const created = await act.run(
      async () => {
        try {
          return await api.createJob({
            title: title.trim(),
            businessKey: businessKey.trim() || undefined,
            payload,
            confirmDuplicate,
          });
        } catch (e) {
          dup = duplicateSource(e);
          throw e;
        }
      },
      "Задание создано",
    );
    if (created) {
      setTitle("");
      setBusinessKey("");
      setKey("");
      setValue("");
      setConfirmDuplicate(false);
      onCreated();
    } else {
      setSimilar(dup);
    }
  }

  return (
    <form className="card form" onSubmit={submit}>
      <h2>Новое задание</h2>
      <label>
        <span>Заголовок *</span>
        <input
          value={title}
          onChange={(e) => setTitle(e.target.value)}
          placeholder="Например: Передать заявку в биллинг"
          required
        />
      </label>
      <label>
        <span>Ключ идемпотентности (UUID, необязательно)</span>
        <input
          value={businessKey}
          onChange={(e) => setBusinessKey(e.target.value)}
          placeholder="00000000-0000-0000-0000-000000000000"
        />
      </label>
      <div className="row2">
        <label>
          <span>Поле данных</span>
          <input value={key} onChange={(e) => setKey(e.target.value)} placeholder="amount" />
        </label>
        <label>
          <span>Значение</span>
          <input value={value} onChange={(e) => setValue(e.target.value)} placeholder="1000" />
        </label>
      </div>
      <label className="check">
        <input
          type="checkbox"
          checked={confirmDuplicate}
          onChange={(e) => setConfirmDuplicate(e.target.checked)}
        />
        <span>Подтверждаю, что это не дубликат</span>
      </label>
      <button type="submit" className="btn primary" disabled={act.busy || !title.trim()}>
        {act.busy ? "Отправка…" : "Создать и отправить"}
      </button>
      {act.error && (
        <div className="banner error">
          {act.error}
          {similar && <div className="mono">похожее задание: {similar}</div>}
        </div>
      )}
      {act.note && <div className="banner ok">{act.note}</div>}
    </form>
  );
}

function fmt(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) {
    return iso;
  }
  return d.toLocaleString("ru-RU", { dateStyle: "short", timeStyle: "medium" });
}
