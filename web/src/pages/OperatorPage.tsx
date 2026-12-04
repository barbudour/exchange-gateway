import { useState } from "react";
import { api } from "../api/client";
import type {
  DeclaredRow,
  DivergenceRow,
  JobDetail,
  QueueRow,
  ReportRow,
} from "../api/types";
import { useAsync } from "../lib/useAsync";
import { StateBadge, useAction, useUserSync } from "../lib/ui";

const STATES = [
  "ACCEPTED",
  "IN_PROCESS",
  "EXECUTED",
  "DECLARED_BY_OPERATOR",
  "ACTION_REQUIRED",
  "PERMANENT_ERROR",
];

export function OperatorPage() {
  const [state, setState] = useState("");
  const queue = useAsync<QueueRow[]>(() => api.operatorQueue(state || undefined), [state]);
  const user = useUserSync(queue.reload);
  const [selected, setSelected] = useState<string | null>(null);

  return (
    <section className="page">
      <header className="page-head">
        <h1>Очередь обмена</h1>
        <div className="controls">
          <select
            aria-label="Фильтр по состоянию"
            value={state}
            onChange={(e) => setState(e.target.value)}
          >
            <option value="">все состояния</option>
            {STATES.map((s) => (
              <option key={s} value={s}>
                {s}
              </option>
            ))}
          </select>
          <button type="button" className="btn" onClick={queue.reload} disabled={queue.loading}>
            Обновить
          </button>
        </div>
      </header>

      {queue.error && <div className="banner error">{queue.error}</div>}
      {queue.loading && <div className="muted">Загрузка…</div>}
      {queue.data && queue.data.length === 0 && <div className="muted">Заданий нет.</div>}

      {queue.data && queue.data.length > 0 && (
        <table className="table">
          <thead>
            <tr>
              <th>Задание</th>
              <th>businessKey</th>
              <th>Состояние</th>
              <th>Витрина</th>
              <th />
            </tr>
          </thead>
          <tbody>
            {queue.data.map((j) => (
              <tr key={j.id} className={selected === j.id ? "row active" : "row"}>
                <td>{j.title}</td>
                <td className="mono small">{j.businessKey}</td>
                <td>
                  <StateBadge state={j.internalState} />
                </td>
                <td>
                  <StateBadge state={j.initiatorView} />
                </td>
                <td>
                  <button
                    type="button"
                    className="link"
                    onClick={() => setSelected(selected === j.id ? null : j.id)}
                  >
                    {selected === j.id ? "Скрыть" : "Открыть"}
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}

      {selected && <JobPanel id={selected} key={selected} user={user} onChange={queue.reload} />}

      <DivergencesPanel />
      <ReportPanel />
    </section>
  );
}

function JobPanel({
  id,
  user,
  onChange,
}: {
  id: string;
  user: string;
  onChange: () => void;
}) {
  const detail = useAsync<JobDetail>(() => api.operatorJob(id));
  const act = useAction();
  const [reason, setReason] = useState("");
  const [title, setTitle] = useState("");
  const [payloadKey, setPayloadKey] = useState("");
  const [payloadValue, setPayloadValue] = useState("");
  const [reconcile, setReconcile] = useState<string | null>(null);

  const hasTemporary =
    detail.data?.attempts.some((a) => a.errorKind === "TEMPORARY") ?? false;
  const canEdit = detail.data?.internalState === "ACTION_REQUIRED";

  async function doRetry() {
    const res = await act.run(() => api.retry(id), "Повторная отправка выполнена");
    if (res) {
      detail.reload();
      onChange();
    }
  }

  async function doDeclare() {
    const res = await act.run(() => api.declare(id, reason), "Исполнение объявлено");
    if (res) {
      setReason("");
      detail.reload();
      onChange();
    }
  }

  async function doEdit(e: React.FormEvent) {
    e.preventDefault();
    const payload: Record<string, string> = {};
    if (payloadKey.trim()) {
      payload[payloadKey.trim()] = payloadValue;
    }
    const res = await act.run(
      () => api.editContent(id, title.trim(), payload),
      "Содержание исправлено, задание вернулось в работу",
    );
    if (res) {
      setTitle("");
      setPayloadKey("");
      setPayloadValue("");
      detail.reload();
      onChange();
    }
  }

  async function doReconcile() {
    try {
      const res = await api.reconcile(id);
      setReconcile(JSON.stringify(res, null, 2));
      onChange();
    } catch (err) {
      act.setError(String(err));
    }
  }

  return (
    <section className="card">
      <h2>Задание оператора</h2>
      {detail.error && <div className="banner error">{detail.error}</div>}
      {detail.data && (
        <>
          <dl className="kv">
            <dt>Заголовок</dt>
            <dd>{detail.data.title}</dd>
            <dt>businessKey</dt>
            <dd className="mono">{detail.data.businessKey}</dd>
            <dt>Внутреннее состояние</dt>
            <dd>
              <StateBadge state={detail.data.internalState} />
            </dd>
            <dt>Витрина инициатора</dt>
            <dd>
              <StateBadge state={detail.data.initiatorView} />
            </dd>
            <dt>Результат подтверждён</dt>
            <dd>{detail.data.resultConfirmed ? "да" : "нет"}</dd>
          </dl>

          <h3>Попытки доставки</h3>
          {detail.data.attempts.length === 0 ? (
            <div className="muted">Попыток нет.</div>
          ) : (
            <table className="table compact">
              <thead>
                <tr>
                  <th>deliveryId</th>
                  <th>Состояние</th>
                  <th>Ошибка</th>
                  <th>Код</th>
                  <th>Время</th>
                </tr>
              </thead>
              <tbody>
                {detail.data.attempts.map((a) => (
                  <tr key={a.deliveryId}>
                    <td className="mono small">{a.deliveryId}</td>
                    <td>{a.state}</td>
                    <td>{a.errorKind || "—"}</td>
                    <td>{a.responseCode || "—"}</td>
                    <td className="mono small">{a.attemptedAt}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}

          <h3>Действия</h3>
          <div className="actions">
            <button
              type="button"
              className="btn"
              onClick={doRetry}
              disabled={act.busy}
              title="Перенаправить задание во внешнюю систему"
            >
              Повторить отправку
            </button>
            <button type="button" className="btn" onClick={doReconcile} disabled={act.busy}>
              Сверить с эмулятором
            </button>
          </div>

          <div className="grid2">
            <div className="box">
              <h4>Объявить исполнение</h4>
              <p className="hint">
                Доступно после неудачной отправки. Результат не подтверждается —
                инициатор увидит «Ждём результат».
              </p>
              <input
                value={reason}
                onChange={(e) => setReason(e.target.value)}
                placeholder="Причина / комментарий"
              />
              <button
                type="button"
                className="btn"
                onClick={doDeclare}
                disabled={act.busy || !hasTemporary}
                title={
                  hasTemporary
                    ? undefined
                    : "объявление допустимо после неудачной отправки"
                }
              >
                Объявить выполненным
              </button>
              {detail.data.declarations.length > 0 && (
                <ul className="plain small">
                  {detail.data.declarations.map((d, i) => (
                    <li key={`${d.at}-${i}`}>
                      {d.operator} · {d.at}
                      {d.reason ? ` · ${d.reason}` : ""}
                    </li>
                  ))}
                </ul>
              )}
            </div>

            <form className="box" onSubmit={doEdit}>
              <h4>Исправить содержание</h4>
              <p className="hint">
                {canEdit
                  ? "Задание вернётся в работу; ключ идемпотентности не меняется."
                  : "Правка доступна для заданий, отклонённых по содержанию; заголовок обязателен."}
              </p>
              <input
                value={title}
                onChange={(e) => setTitle(e.target.value)}
                placeholder="Новый заголовок"
                required
              />
              <div className="row2">
                <input
                  value={payloadKey}
                  onChange={(e) => setPayloadKey(e.target.value)}
                  placeholder="поле"
                />
                <input
                  value={payloadValue}
                  onChange={(e) => setPayloadValue(e.target.value)}
                  placeholder="значение"
                />
              </div>
              <button type="submit" className="btn primary" disabled={act.busy || !title.trim()}>
                Сохранить и вернуть в работу
              </button>
            </form>
          </div>

          <h3>События</h3>
          <ol className="timeline small">
            {detail.data.events.map((e, i) => (
              <li key={`${e.at}-${i}`}>
                <span className="mono">{e.at}</span> — {e.kind}
                {e.actor ? ` · ${e.actor}` : ""}
              </li>
            ))}
          </ol>

          {reconcile && (
            <>
              <h3>Результат сверки</h3>
              <pre className="pre">{reconcile}</pre>
            </>
          )}

          {act.error && <div className="banner error">{act.error}</div>}
          {act.note && <div className="banner ok">{act.note}</div>}
          <div className="hint">действие от имени {user || "—"}</div>
        </>
      )}
    </section>
  );
}

function DivergencesPanel() {
  const div = useAsync(() => api.divergences());

  return (
    <section className="card">
      <h2>
        Расхождения{div.data ? ` (${div.data.count})` : ""}
      </h2>
      {div.error && <div className="banner error">{div.error}</div>}
      {div.data && div.data.count === 0 && <div className="muted">Расхождений нет.</div>}
      {div.data && div.data.count > 0 && (
        <table className="table compact">
          <thead>
            <tr>
              <th>Задание</th>
              <th>Время</th>
              <th>Детали</th>
            </tr>
          </thead>
          <tbody>
            {div.data.divergences.map((d: DivergenceRow, i: number) => (
              <tr key={`${d.jobId}-${i}`}>
                <td className="mono small">{d.jobId}</td>
                <td className="mono small">{d.at}</td>
                <td className="mono small">{d.details}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <button type="button" className="btn subtle" onClick={div.reload}>
        Обновить
      </button>
    </section>
  );
}

function ReportPanel() {
  const rep = useAsync(() => api.report());

  return (
    <section className="card">
      <h2>Отчёт по подтверждённому исполнению</h2>
      {rep.error && <div className="banner error">{rep.error}</div>}
      {rep.data && rep.data.executed.length === 0 && (
        <div className="muted">Подтверждённых исполнений нет.</div>
      )}
      {rep.data && rep.data.executed.length > 0 && (
        <table className="table compact">
          <thead>
            <tr>
              <th>businessKey</th>
              <th>Задание</th>
              <th>Подтвердил</th>
              <th>Когда</th>
              <th>acceptedSeqn</th>
              <th>Результат</th>
            </tr>
          </thead>
          <tbody>
            {rep.data.executed.map((r: ReportRow) => (
              <tr key={r.businessKey}>
                <td className="mono small">{r.businessKey}</td>
                <td>{r.title}</td>
                <td>{r.confirmedBy}</td>
                <td className="mono small">{r.confirmedAt}</td>
                <td className="mono small">{r.acceptedSeqn}</td>
                <td>{r.resultStatus || "—"}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}

      <h3>Объявлено, но не подтверждено</h3>
      {rep.data && rep.data.declaredNotConfirmed.length === 0 && (
        <div className="muted">Таких заданий нет.</div>
      )}
      {rep.data && rep.data.declaredNotConfirmed.length > 0 && (
        <ul className="plain">
          {rep.data.declaredNotConfirmed.map((d: DeclaredRow) => (
            <li key={d.businessKey}>
              {d.title} <span className="mono small">{d.businessKey}</span> —{" "}
              <span className="hint">{d.note}</span>
            </li>
          ))}
        </ul>
      )}
      <button type="button" className="btn subtle" onClick={rep.reload}>
        Обновить
      </button>
    </section>
  );
}
