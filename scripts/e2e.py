#!/usr/bin/env python3
"""Сквозной сценарий на живом стенде: права, потеря ответа, повтор, сверка, отчёт.

Проверяет существенные правила из вводных на реальных app + emulator + PostgreSQL.
Ожидает поднятый `docker compose up -d` и чистую БД; чужие задания не трогает —
создаёт свои и работает только с их businessKey.
"""

import argparse
import json
import sys
import time
import urllib.error
import urllib.request
import uuid

INITIATOR = "ivan"
OPERATOR = "ops"
ANONYMOUS = None

failures = []


def call(method, url, body=None, user=None, timeout=20):
    if not url.startswith(("http://", "https://")):
        raise ValueError(f"недопустимая схема адреса: {url}")
    data = None if body is None else json.dumps(body).encode()
    req = urllib.request.Request(  # noqa: S310 — схема проверена выше
        url, data=data, method=method
    )
    if data is not None:
        req.add_header("Content-Type", "application/json")
    if user is not None:
        req.add_header("X-User", user)
    try:
        with urllib.request.urlopen(  # noqa: S310 — адрес задан оператором сценария
            req, timeout=timeout
        ) as resp:
            raw = resp.read().decode() or "{}"
            return resp.status, raw
    except urllib.error.HTTPError as err:
        return err.code, err.read().decode()


def check(name, ok, detail=""):
    mark = "OK " if ok else "FAIL"
    print(f"  [{mark}] {name}" + (f" — {detail}" if detail and not ok else ""))
    if not ok:
        failures.append(name)
    return ok


def wait_for(url, seconds=60):
    deadline = time.time() + seconds
    while time.time() < deadline:
        try:
            status, _ = call("GET", url)
            if status == 200:
                return True
        except OSError:
            pass
        time.sleep(1)
    return False


def set_mode(emulator, business_key, mode):
    payload = {"businessKey": str(business_key), "mode": mode}
    status, _ = call("POST", f"{emulator}/scenarios", payload)
    return status == 200


def create_job(app, title):
    # Заголовок и payload уникальны на прогон: дедупликация по содержимому (окно 30 с)
    # иначе отдаст 409 на повторном прогоне с тем же стендом.
    unique_title = f"{title} {uuid.uuid4().hex[:8]}"
    status, raw = call(
        "POST",
        f"{app}/api/initiator/jobs",
        {"title": unique_title, "payload": {"kind": "e2e", "run": uuid.uuid4().hex}},
        INITIATOR,
    )
    if status != 201:
        raise SystemExit(f"не удалось создать задание: HTTP {status} {raw[:300]}")
    return json.loads(raw)


def job_state(app, job_id):
    status, raw = call("GET", f"{app}/api/operator/jobs/{job_id}", user=OPERATOR)
    return json.loads(raw) if status == 200 else {}


def wait_state(app, job_id, expected, seconds=60):
    deadline = time.time() + seconds
    last = {}
    while time.time() < deadline:
        last = job_state(app, job_id)
        if last.get("internalState") == expected:
            return last
        time.sleep(1)
    return last


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", default="http://localhost:8080")
    parser.add_argument("--emulator", default="http://localhost:8081")
    parser.add_argument("--wait", type=int, default=60)
    args = parser.parse_args()

    run_tag = uuid.uuid4().hex[:8]

    print("== готовность стенда")
    if not check("app healthy", wait_for(f"{args.url}/actuator/health", args.wait)):
        raise SystemExit("стенд не поднят")
    check("emulator healthy", wait_for(f"{args.emulator}/actuator/health", args.wait))

    print("== права доступа")
    status, _ = call("GET", f"{args.url}/api/initiator/jobs", user=ANONYMOUS)
    check("без X-User инициатора — 401", status == 401, f"HTTP {status}")
    status, _ = call("GET", f"{args.url}/api/operator/jobs", user=ANONYMOUS)
    check("без X-User оператора — 401", status == 401, f"HTTP {status}")
    status, _ = call("GET", f"{args.url}/api/operator/jobs", user=INITIATOR)
    check("инициатор в API оператора — 403", status == 403, f"HTTP {status}")
    status, _ = call("POST", f"{args.url}/api/initiator/jobs", {"title": "x"}, OPERATOR)
    check("оператор в API инициатора — 403", status == 403, f"HTTP {status}")

    print("== потеря ответа после исполнения")
    lost = uuid.uuid4()
    check(
        "сценарий LOSE_RESPONSE_AFTER_EXECUTION",
        set_mode(args.emulator, lost, "LOSE_RESPONSE_AFTER_EXECUTION"),
    )
    status, raw = call(
        "POST",
        f"{args.url}/api/initiator/jobs",
        {
            # Заголовок и payload уникальны на прогон: иначе дедупликация (окно 30 с)
            # ответит 409 на повторном запуске сценария на том же стенде.
            "title": f"e2e потеря ответа {run_tag}",
            "businessKey": str(lost),
            "payload": {"kind": "e2e", "run": run_tag},
        },
        INITIATOR,
    )
    check("задание создано", status == 201, f"HTTP {status} {raw[:200]}")
    created = json.loads(raw) if status == 201 else {}
    lost_id = created.get("id") or created.get("jobId")

    state = wait_state(args.url, lost_id, "EXECUTED", args.wait)
    check(
        "потерянный ответ: задание исполнено (EXECUTED), а не ушло в повтор",
        state.get("internalState") == "EXECUTED",
        f"state={state.get('internalState')}",
    )
    check(
        "витрина инициатора — DONE",
        state.get("initiatorView") == "DONE",
        f"view={state.get('initiatorView')}",
    )
    status, raw = call("GET", f"{args.emulator}/executions?businessKey={lost}", user=None)
    execution = json.loads(raw) if status == 200 else {}
    check(
        "эмулятор исполнил ровно один раз",
        execution.get("executedCount") == 1,
        f"executedCount={execution.get('executedCount')}",
    )

    status, raw = call("GET", f"{args.url}/api/operator/jobs/{lost_id}/reconcile", user=OPERATOR)
    report = json.loads(raw) if status == 200 else {}
    check("сверка отвечает 200", status == 200, f"HTTP {status}")
    check(
        "сверка подтвердила исполнение (executedByEmulator=1)",
        report.get("executedByEmulator") == 1,
        json.dumps(report, ensure_ascii=False)[:200],
    )

    print("== повтор после постоянной ошибки не дублирует исполнение")
    set_mode(args.emulator, lost, "NORMAL")
    status, raw = call("POST", f"{args.url}/api/operator/jobs/{lost_id}/retry", user=OPERATOR)
    check("повтор принят", status == 200, f"HTTP {status} {raw[:200]}")
    wait_state(args.url, lost_id, "EXECUTED", args.wait)
    status, raw = call("GET", f"{args.emulator}/executions?businessKey={lost}", user=None)
    again = json.loads(raw) if status == 200 else {}
    check(
        "после повтора в эмуляторе по-прежнему одно исполнение",
        again.get("executedCount") == 1,
        f"executedCount={again.get('executedCount')}",
    )

    print("== обычная доставка")
    status, raw = call(
        "POST",
        f"{args.url}/api/initiator/jobs",
        {"title": f"e2e обычное {run_tag}", "payload": {"kind": "e2e", "run": run_tag}},
        INITIATOR,
    )
    ok_id = (json.loads(raw) if status == 201 else {}).get("id")
    check("задание создано", status == 201, f"HTTP {status}")
    done = wait_state(args.url, ok_id, "EXECUTED", args.wait)
    check("состояние EXECUTED", done.get("internalState") == "EXECUTED", done.get("internalState"))
    check("витрина инициатора DONE", done.get("initiatorView") == "DONE", done.get("initiatorView"))
    check(
        "результат подтверждён",
        done.get("resultConfirmed") is True,
        str(done.get("resultConfirmed")),
    )

    status, raw = call("GET", f"{args.url}/api/operator/divergences", user=OPERATOR)
    divergences = json.loads(raw) if status == 200 else {}
    mine = [d for d in divergences.get("divergences", []) if d.get("jobId") in (lost_id, ok_id)]
    check(
        "в очередях расхождений нет моих заданий",
        not mine,
        json.dumps(mine, ensure_ascii=False)[:300],
    )

    status, raw = call("GET", f"{args.url}/api/operator/report", user=OPERATOR)
    report = json.loads(raw) if status == 200 else {}
    executed_ids = {e.get("businessKey") for e in report.get("executed", [])}
    lost_key = str(lost)
    status, raw = call("GET", f"{args.url}/api/operator/jobs/{ok_id}", user=OPERATOR)
    ok_key = (json.loads(raw) if status == 200 else {}).get("businessKey")
    check(
        "отчёт содержит оба задания как исполненные",
        {lost_key, ok_key} <= executed_ids,
        f"нет в отчёте: {(executed_ids and {lost_key, ok_key} - executed_ids) or executed_ids}",
    )
    check(
        "объявленные без подтверждения не содержат мои задания",
        all(
            d.get("businessKey") not in (lost_key, ok_key)
            for d in report.get("declaredNotConfirmed", [])
        ),
    )

    print()
    if failures:
        print(f"ПРОВАЛЬЕНО проверок: {len(failures)} — {failures}")
        return 1
    print("Все сквозные проверки пройдены.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
