import { useEffect, useState } from "react";
import { api, describeFailure, getCreds, setUser } from "./api/client";
import type { JobDetail } from "./api/types";
import { InitiatorPage } from "./pages/InitiatorPage";
import { OperatorPage } from "./pages/OperatorPage";

type Tab = "initiator" | "operator";

const DEMO_USERS = [
  { id: "ivan", label: "Иван — инициатор" },
  { id: "ops", label: "Оператор обмена" },
];

export function App() {
  const [tab, setTab] = useState<Tab>("initiator");
  const [user, setUserState] = useState(getCreds().user);
  const [denied, setDenied] = useState<string | null>(null);

  function switchUser(id: string) {
    setUser(id);
    setUserState(id);
    setDenied(null);
  }

  return (
    <div className="app">
      <header className="topbar">
        <div className="brand">Обмен заданиями</div>
        <nav className="tabs">
          <button
            type="button"
            className={tab === "initiator" ? "tab active" : "tab"}
            onClick={() => setTab("initiator")}
          >
            Инициатор
          </button>
          <button
            type="button"
            className={tab === "operator" ? "tab active" : "tab"}
            onClick={() => setTab("operator")}
          >
            Оператор
          </button>
        </nav>
        <label className="user">
          <span>Пользователь</span>
          <select value={user} onChange={(e) => switchUser(e.target.value)}>
            <option value="">— не выбран —</option>
            {DEMO_USERS.map((u) => (
              <option key={u.id} value={u.id}>
                {u.label}
              </option>
            ))}
          </select>
        </label>
      </header>

      {!user && (
        <div className="banner warn">
          Пользователь не выбран: сервер вернёт 401. Выберите демо-пользователя в шапке.
        </div>
      )}

      <main className="content">
        {tab === "initiator" ? <InitiatorPage /> : <OperatorPage />}
      </main>

      {denied && <div className="banner error">{denied}</div>}
      <footer className="foot">
        Демонстрация: ограничения проверяются на сервере по заголовку <code>X-User</code>.
      </footer>

      <UserSync onDenied={setDenied} />
    </div>
  );
}

/** Следит за сменой пользователя, чтобы сбросить открытые карточки. */
function UserSync({ onDenied }: { onDenied: (v: string | null) => void }) {
  const [job, setJob] = useState<JobDetail | null>(null);
  useEffect(() => {
    if (!job) {
      onDenied(null);
    }
  }, [job, onDenied]);

  useEffect(() => {
    api
      .report()
      .catch((e) => {
        if (getCreds().user === "ivan") {
          describeFailure(e);
        }
      })
      .finally(() => setJob(null));
  }, []);
  return null;
}
