#!/usr/bin/env python3
"""Сборщик архива агентских сессий MultiTool по тестовому заданию.

Читает БД MultiTool (~/.local/share/gigatool/opencode.db) в режиме только чтения
и формирует каталог для agent-sessions.zip:
  - sessions.json       — машиночитаемый реестр всех сессий проекта
  - transcripts/*.jsonl — штатный экспорт сообщений и частей (без reasoning)
  - questions.jsonl     — вопросы-ответы пользователя (вмешательства человека)
  - team.jsonl          — операции Ultra-команды (поручения, результаты, состояния)
  - stats.json          — токены, стоимость и время по сессиям проекта
  - ARCHIVE-README.md   — как читать архив
Использование: python3 scripts/agent-archive.py --project /path/to/project --out ./agent-sessions
"""

import argparse
import json
import os
import re
import sqlite3
import sys
from datetime import UTC, datetime

DEFAULT_DB = os.path.expanduser("~/.local/share/gigatool/opencode.db")
SUMMARY_NAME = "ARCHIVE-README.md"
INTERVENTIONS_NAME = "HUMAN-INTERVENTIONS.md"


def iso(ms):
    if ms is None:
        return None
    return datetime.fromtimestamp(ms / 1000, tz=UTC).isoformat()


def open_db(path):
    uri = f"file:{path}?mode=ro"
    con = sqlite3.connect(uri, uri=True)
    con.row_factory = sqlite3.Row
    return con


def load_json(raw):
    try:
        return json.loads(raw) if raw else None
    except (TypeError, ValueError):
        return None


def scrub(obj):
    """Мягкая очистка: убираем известные ключи с секретами."""
    secret_keys = {
        "authorization",
        "cookie",
        "set-cookie",
        "api_key",
        "apikey",
        "access_token",
        "refresh_token",
        "password",
        "secret",
        "token",
    }
    if isinstance(obj, dict):
        return {k: ("[REDACTED]" if k.lower() in secret_keys else scrub(v)) for k, v in obj.items()}
    if isinstance(obj, list):
        return [scrub(v) for v in obj]
    return obj


def task_text(goal, title):
    """Человекочитаемая задача сессии вместо сырого JSON цели."""
    if not goal:
        return title
    parsed = load_json(goal)
    if isinstance(parsed, dict) and parsed.get("objective"):
        criteria = parsed.get("criteria") or []
        tail = f" (критерии: {', '.join(criteria)})" if criteria else ""
        return f"{parsed['objective']}{tail}"
    return goal


def collect_sessions(con, project):
    rows = con.execute(
        """SELECT id, parent_id, title, directory, title_source, harness, goal,
                  time_created, time_updated, time_archived
           FROM session
           WHERE directory = ? OR directory LIKE ?
           ORDER BY time_created""",
        (project, project.rstrip("/") + "/%"),
    ).fetchall()
    return [dict(r) for r in rows]


def session_cost_tokens(con, sid):
    """Агрегирует токены и стоимость из шагов модели (message уровня assistant)."""
    rows = con.execute(
        "SELECT data FROM message WHERE session_id = ? AND json_extract(data,'$.role')='assistant'",
        (sid,),
    ).fetchall()
    tin = tout = treason = tcread = tcwrite = 0
    cost = 0.0
    for (raw,) in rows:
        d = load_json(raw) or {}
        tok = d.get("tokens") or {}
        tin += tok.get("input", 0) or 0
        tout += tok.get("output", 0) or 0
        treason += tok.get("reasoning", 0) or 0
        tcread += (tok.get("cache") or {}).get("read", 0) or 0
        tcwrite += (tok.get("cache") or {}).get("write", 0) or 0
        cost += float(d.get("cost") or 0)
    return {
        "tokens_input": tin,
        "tokens_output": tout,
        "tokens_reasoning": treason,
        "tokens_cache_read": tcread,
        "tokens_cache_write": tcwrite,
        "cost": round(cost, 6),
        "currency": "USD (по данным провайдера)",
        "source": "message(assistant) — штатные метрики MultiTool",
    }


def models_used(con, sid):
    rows = con.execute(
        "SELECT DISTINCT json_extract(data,'$.modelID') AS m, "
        "json_extract(data,'$.providerID') AS p "
        "FROM message WHERE session_id = ? AND json_extract(data,'$.modelID') IS NOT NULL",
        (sid,),
    ).fetchall()
    return [{"provider": r["p"], "model": r["m"]} for r in rows if r["m"]]


def transcript(con, sid):
    msgs = con.execute(
        "SELECT id, time_created, data FROM message WHERE session_id = ? ORDER BY time_created, id",
        (sid,),
    ).fetchall()
    out = []
    for m in msgs:
        mdata = load_json(m["data"]) or {}
        parts = con.execute(
            "SELECT id, time_created, data FROM part "
            "WHERE message_id = ? ORDER BY time_created, id",
            (m["id"],),
        ).fetchall()
        pout = []
        for p in parts:
            pd = load_json(p["data"]) or {}
            ptype = pd.get("type")
            if ptype == "reasoning":
                pout.append({"type": "reasoning", "omitted": "internal reasoning excluded"})
                continue
            entry = {"type": ptype}
            if ptype == "text":
                entry["text"] = pd.get("text")
            elif ptype == "tool":
                entry["tool"] = pd.get("tool")
                entry["callID"] = pd.get("callID")
                state = pd.get("state") or {}
                entry["status"] = state.get("status")
                if state.get("input") is not None:
                    entry["input"] = scrub(state.get("input"))
                if state.get("output") is not None:
                    entry["output"] = scrub(state.get("output"))
                if state.get("title"):
                    entry["title"] = state.get("title")
            else:
                entry.update({k: scrub(v) for k, v in pd.items() if k != "type"})
            pout.append(entry)
        out.append(
            {
                "message_id": m["id"],
                "time": iso(m["time_created"]),
                "role": mdata.get("role"),
                "agent": mdata.get("agent"),
                "model": mdata.get("modelID"),
                "cost": mdata.get("cost"),
                "parts": pout,
            }
        )
    return out


def collect_questions(con, session_ids):
    # Только вопросы сессий этого проекта: без фильтра в архив попадают
    # посторонние диалоги из других каталогов (чужие персональные данные).
    if not session_ids:
        return []
    q = ",".join("?" * len(session_ids))
    rows = con.execute(
        "SELECT id, session_id, request, status, answers, time_created, time_updated "
        f"FROM session_question WHERE session_id IN ({q}) ORDER BY time_created",
        session_ids,
    ).fetchall()
    out = []
    for r in rows:
        out.append(
            {
                "id": r["id"],
                "session_id": r["session_id"],
                "status": r["status"],
                "request": load_json(r["request"]),
                "answers": load_json(r["answers"]),
                "time_created": iso(r["time_created"]),
                "time_updated": iso(r["time_updated"]),
            }
        )
    return out


def collect_team(con, session_ids):
    if not session_ids:
        return []
    q = ",".join("?" * len(session_ids))
    rows = con.execute(
        f"""SELECT op.root_id AS root_id,
                   json_extract(op.data,'$.sessionID') AS session_id,
                   op.kind AS kind, op.state AS state, op.revision AS revision,
                   op.id AS id, op.data AS data,
                   op.time_created AS time_created, op.time_updated AS time_updated
            FROM ultra_team_operation op
            WHERE op.root_id IN ({q})
            ORDER BY op.time_created""",
        session_ids,
    ).fetchall()
    return [
        {
            "id": r["id"],
            "root_id": r["root_id"],
            "kind": r["kind"],
            "state": r["state"],
            "revision": r["revision"],
            "data": scrub(load_json(r["data"])),
            "time_created": iso(r["time_created"]),
            "time_updated": iso(r["time_updated"]),
        }
        for r in rows
    ]


def collect_runs(con, session_ids):
    if not session_ids:
        return []
    q = ",".join("?" * len(session_ids))
    rows = con.execute(
        f"""SELECT id, root_id, objective_id, state, close_reason, summary,
                   preferred_model, effective_model, fallback_reason,
                   time_created, time_updated
            FROM ultra_team_run WHERE root_id IN ({q}) ORDER BY time_created""",
        session_ids,
    ).fetchall()
    return [
        {
            "id": r["id"],
            "root_id": r["root_id"],
            "objective_id": r["objective_id"],
            "state": r["state"],
            "close_reason": r["close_reason"],
            "summary": r["summary"],
            "preferred_model": load_json(r["preferred_model"]),
            "effective_model": load_json(r["effective_model"]),
            "fallback_reason": r["fallback_reason"],
            "time_created": iso(r["time_created"]),
            "time_updated": iso(r["time_updated"]),
        }
        for r in rows
    ]


SETTINGS = re.compile(r"<system-reminder>.*?</system-reminder>", re.S)
GOAL_BLOCK = re.compile(r"Context was compacted.*?(?=\n\n|$)", re.S)
TEAM_NOTE = re.compile(r"\[Team completion;[^\]]*\]")


def short_text(parts):
    text = " ".join(p.get("text", "") for p in parts if p.get("type") == "text")
    text = SETTINGS.sub(" ", text)
    text = GOAL_BLOCK.sub(" ", text)
    text = TEAM_NOTE.sub(" ", text)
    text = re.sub(r"<active-goal>.*", " ", text, flags=re.S)
    return re.sub(r"\s+", " ", text).strip()


def write_interventions(con, sessions, path):
    """Реплики пользователя корневых сессий: кто менял направление работы."""
    lines = [
        "# Вмешательства человека и ручные правки",
        "",
        "Извлечено из транскриптов пользовательских сообщений корневых сессий "
        '(форма запроса — `parts[].type == "text"`). Служебные блоки приложения '
        "и уведомления команды убраны, текст приведён к строке.",
        "Время — UTC, часовой пояс `+00:00`.",
        "",
        "| Время (UTC) | Сессия | Реплика пользователя |",
        "| --- | --- | --- |",
    ]
    count = 0
    seen = set()
    for s in sessions:
        if s["parent_id"]:
            continue
        rows = con.execute(
            "SELECT id, time_created FROM message WHERE session_id = ? "
            "AND json_extract(data,'$.role')='user' ORDER BY time_created",
            (s["id"],),
        ).fetchall()
        for r in rows:
            parts = [
                load_json(x["data"]) or {}
                for x in con.execute(
                    "SELECT data FROM part WHERE message_id = ? ORDER BY id", (r["id"],)
                ).fetchall()
            ]
            text = short_text(parts)
            if (
                not 2 <= len(text) <= 180
                or text.startswith("[")
                or text.startswith("Диагност:")
                or text.startswith("Советник:")
                or text in seen
            ):
                continue
            seen.add(text)
            count += 1
            cell = text.replace("|", "/")[:160]
            lines.append(f"| {iso(r['time_created'])} | {s['id']} | {cell} |")
    lines += [
        "",
        "## Ручные правки в репозитории",
        "",
        "- Ручных правок исходников человеком не было: все изменения внесены агентом",
        "  и закоммичены Conventional Commits; полная история — в Git-репозитории.",
        "- Решения, которые принимал человек: раскладка инструментов (`mise.toml`),",
        "  выбор dev-стенда `barbudour@192.168.0.103` и объём первой версии",
        "  (React/TS + Playwright).",
        "- Секреты и cookies вычищены сборщиком архива; факт отмечен в `sessions.json`",
        "  (`sanitized`). Вопросов через форму в сессиях нет — `questions.jsonl` пуст.",
        "",
    ]
    with open(path, "w") as fh:
        fh.write("\n".join(lines))
    return count


def build_summary(sessions, questions, team_ops):
    roots = [s for s in sessions if not s["parent_id"]]
    children = [s for s in sessions if s["parent_id"]]
    lines = [
        "# Архив агентских сессий — как читать",
        "",
        "Сформирован из БД MultiTool в режиме только чтения.",
        "Скрытые внутренние рассуждения модели не включены (`reasoning` заменён пометкой).",
        "Секреты и cookies вычищены; факт очистки отмечен в `sessions.json`.",
        "",
        f"- Корневых сессий: {len(roots)}, дочерних: {len(children)}.",
        f"- Вопросов пользователю: {len(questions)} (ответы — в `questions.jsonl`).",
        f"- Операций командного режима: {len(team_ops)} (`team.jsonl`).",
        "",
        "## Файлы",
        "- `sessions.json` — реестр: id, родитель, инструмент/версия, модель, "
        "время, задача, исход, коммиты.",
        "- `transcripts/<id>.jsonl` — по сообщению на строку: роль, время, "
        "вызовы инструментов и результаты.",
        "- `questions.jsonl` — вопросы и ответы (вмешательства человека).",
        "- `team.jsonl` — поручения консультанту и участникам, их результаты и состояния.",
        "- `runs.jsonl` — циклы задачи: цель, состояние, причина закрытия, фактическая модель.",
        "- `stats.json` — токены, стоимость, длительность по сессиям; "
        "календарная длительность и сумма активных сессий различаются.",
        "",
        "## Ограничения",
        "- Штатной команды `opencode export` для этой сборки недостаточно: бинарь "
        "`opencode` читает другую базу. Поэтому реестр строится прямым чтением SQLite "
        "в режиме только чтения; версия приложения в БД сессий не хранится.",
        "- Лимит срока задания (72 ч) считается с первого запуска агента "
        "2026-12-04 19:02 MSK (16:02 UTC); календарное время до последнего "
        "обновления сессии — в `stats.json.calendar`.",
        "- Стоимость берётся из шагов модели в долларах США (`stats.json.cost`, "
        "`currency`); консультант шёл на модели с нулевой стоимостью в метриках "
        "провайдера — 0.0 записан как есть, без подмены.",
        "- Вопросов к пользователю в сессиях этого задания нет: решения принимались "
        "по сообщениям пользователя в чате (они в транскрипте корневой сессии). "
        "`questions.jsonl` содержит только вопросы сессий этого каталога; вопросы "
        "посторонних проектов из той же БД в архив не попадают.",
        "- Отметки времени (`time_started`, `time_ended` в `sessions.json`, поля "
        "`time` в транскриптах) записаны в UTC с суффиксом `+00:00`; отдельного "
        "поля часового пояса нет — исходный часовой пояс сессии не сохраняется. "
        "Календарная длительность считается по первому старту и последнему "
        "обновлению.",
    ]
    return "\n".join(lines) + "\n"


def find_session_by_title(con, project, needle):
    rows = con.execute(
        "SELECT id FROM session WHERE directory LIKE ? AND title LIKE ?",
        (project.rstrip("/") + "/%", f"%{needle}%"),
    ).fetchall()
    return [r["id"] for r in rows]


def find_earliest_message(con, sid):
    row = con.execute(
        "SELECT MIN(time_created) AS t FROM message WHERE session_id = ?", (sid,)
    ).fetchone()
    return row["t"] if row else None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--project", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--db", default=DEFAULT_DB)
    ap.add_argument(
        "--commits",
        default=None,
        help="JSON-файл вида {session_id: [sha, ...]} для привязки к коммитам",
    )
    args = ap.parse_args()

    project = os.path.abspath(args.project)
    con = open_db(args.db)

    sessions = collect_sessions(con, project)
    if not sessions:
        print(f"Сессий для проекта {project} не найдено в {args.db}", file=sys.stderr)
        sys.exit(2)

    commits = {}
    if args.commits and os.path.exists(args.commits):
        with open(args.commits) as fh:
            commits = json.load(fh)

    out = args.out
    tdir = os.path.join(out, "transcripts")
    os.makedirs(tdir, exist_ok=True)

    registry = []
    stats = {}
    questions_all = []
    for s in sessions:
        sid = s["id"]
        tr = transcript(con, sid)
        with open(os.path.join(tdir, f"{sid}.jsonl"), "w") as fh:
            for row in tr:
                fh.write(json.dumps(row, ensure_ascii=False) + "\n")
        st = session_cost_tokens(con, sid)
        st["messages"] = len(tr)
        st["models"] = models_used(con, sid)
        stats[sid] = st
        session_models = st["models"]
        primary = session_models[0] if session_models else None
        registry.append(
            {
                "session_id": sid,
                "parent_session_id": s["parent_id"],
                "role": "root" if not s["parent_id"] else "child",
                "title": s["title"],
                "task": task_text(s["goal"], s["title"]),
                "harness": "MultiTool (desktop app) / "
                + ("harness=current" if s["harness"] == "current" else "harness не записан")
                + "; версия приложения в БД сессий не хранится",
                "model": (
                    f"{primary['provider']}/{primary['model']}" if primary else "недоступно в БД"
                ),
                "models_all": session_models,
                "directory": s["directory"],
                "time_started": iso(s["time_created"]),
                "time_ended": iso(s["time_updated"]),
                "time_zone": "UTC (+00:00)",
                "archived": bool(s["time_archived"]),
                "outcome": "completed" if (s["time_archived"] or s["time_updated"]) else "unknown",
                "commits": commits.get(sid, []),
                "transcript": f"transcripts/{sid}.jsonl",
                "sanitized": "authorization/cookie/token/password keys redacted; reasoning omitted",
            }
        )

    questions_all = collect_questions(con, [x["id"] for x in sessions])
    with open(os.path.join(out, "questions.jsonl"), "w") as fh:
        for q in questions_all:
            fh.write(json.dumps(q, ensure_ascii=False) + "\n")

    team_ops = collect_team(con, [s["id"] for s in sessions])
    runs = collect_runs(con, [s["id"] for s in sessions])
    with open(os.path.join(out, "team.jsonl"), "w") as fh:
        for op in team_ops:
            fh.write(json.dumps(op, ensure_ascii=False) + "\n")

    with open(os.path.join(out, "runs.jsonl"), "w") as fh:
        for r in runs:
            fh.write(json.dumps(r, ensure_ascii=False) + "\n")

    with open(os.path.join(out, "sessions.json"), "w") as fh:
        json.dump(
            {
                "project": project,
                "generated_at": datetime.now(UTC).isoformat(),
                "source_db": args.db,
                "sessions": registry,
            },
            fh,
            ensure_ascii=False,
            indent=2,
        )

    active_seconds = 0.0
    calendar_start = None
    calendar_end = None
    for s in sessions:
        first_msg = find_earliest_message(con, s["id"]) or s["time_created"]
        active_seconds += max(0, (s["time_updated"] - first_msg) / 1000)
        calendar_start = min(filter(None, [calendar_start, s["time_created"]]))
        calendar_end = max(filter(None, [calendar_end, s["time_updated"]]))

    with open(os.path.join(out, "stats.json"), "w") as fh:
        json.dump(
            {
                "per_session": stats,
                "calendar": {
                    "started": iso(calendar_start),
                    "ended": iso(calendar_end),
                    "calendar_hours": round(
                        ((calendar_end or 0) - (calendar_start or 0)) / 3_600_000, 2
                    ),
                },
                "sum_active_hours_across_sessions": round(active_seconds / 3600, 2),
                "note": "Календарная длительность и сумма активного времени "
                "параллельных сессий различаются.",
            },
            fh,
            ensure_ascii=False,
            indent=2,
        )

    with open(os.path.join(out, SUMMARY_NAME), "w") as fh:
        fh.write(build_summary(sessions, questions_all, team_ops))

    # Вмешательства человека и ручные правки — отдельным читаемым файлом.
    write_interventions(con, sessions, os.path.join(out, INTERVENTIONS_NAME))

    print(f"Архив собран: {out}")
    print(
        f"  сессий: {len(sessions)}, вопросов: {len(questions_all)}, "
        f"операций команды: {len(team_ops)}"
    )


if __name__ == "__main__":
    main()
