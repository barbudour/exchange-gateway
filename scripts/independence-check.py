#!/usr/bin/env python3
"""Независимость эмулятора: он исполняет и фиксирует и при остановленном app.

D08 и ADR 0003: эмулятор — источник истины о внешней системе. Проверка останавливает
сервис `app`, отправляет исполнение прямо в эмулятор по известному businessKey,
поднимает `app` обратно и сверяет журнал эмулятора с результатом сверки.

Ожидает поднятый `docker compose up -d` в --project-dir и свободный docker CLI.
Чужие задания не трогает — создаёт своё и работает только с его businessKey.
"""

import argparse
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid

INITIATOR = "ivan"
OPERATOR = "ops"

failures = []


def call(method, url, body=None, user=None, timeout=20):
    if not url.startswith(("http://", "https://")):
        raise ValueError(f"недопустимая схема адреса: {url}")
    data = None if body is None else json.dumps(body).encode()
    req = urllib.request.Request(url, data=data, method=method)
    if data is not None:
        req.add_header("Content-Type", "application/json")
    if user is not None:
        req.add_header("X-User", user)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, resp.read().decode() or "{}"
    except urllib.error.HTTPError as err:
        return err.code, err.read().decode()
    except OSError as err:
        return 0, str(err)


def check(name, ok, detail=""):
    mark = "OK " if ok else "FAIL"
    print(f"  [{mark}] {name}" + (f" — {detail}" if detail and not ok else ""))
    if not ok:
        failures.append(name)
    return ok


def wait_for(url, seconds=90):
    deadline = time.time() + seconds
    while time.time() < deadline:
        status, _ = call("GET", url)
        if status == 200:
            return True
        time.sleep(1)
    return False


def compose(project_dir, action, service):
    # --project-directory не задаёт имя проекта: контейнеры могли быть подняты
    # с -p. Имя берём из COMPOSE_PROJECT_NAME или из имени каталога, как compose.
    project = os.environ.get("COMPOSE_PROJECT_NAME") or os.path.basename(
        os.path.abspath(project_dir)
    )
    cmd = [
        "docker",
        "compose",
        "-p",
        project,
        "--project-directory",
        project_dir,
        action,
        service,
    ]
    result = subprocess.run(cmd, capture_output=True, text=True, timeout=180)
    return result.returncode, (result.stdout + result.stderr).strip()


def scenario(emulator, business_key, mode):
    payload = {"businessKey": str(business_key), "mode": mode}
    status, _ = call("POST", f"{emulator}/scenarios", payload)
    return status == 200


def wait_state(app, job_id, expected_states, seconds=60):
    deadline = time.time() + seconds
    last = {}
    while time.time() < deadline:
        status, raw = call("GET", f"{app}/api/operator/jobs/{job_id}", user=OPERATOR)
        last = json.loads(raw) if status == 200 else {}
        if last.get("internalState") in expected_states:
            return last
        time.sleep(1)
    return last


def journal(emulator, business_key):
    status, raw = call("GET", f"{emulator}/executions?businessKey={business_key}")
    return json.loads(raw) if status == 200 else {}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", default="http://localhost:8080")
    parser.add_argument("--emulator", default="http://localhost:8081")
    parser.add_argument("--project-dir", default=".", help="каталог с docker-compose.yml")
    parser.add_argument("--wait", type=int, default=90)
    parser.add_argument(
        "--negative-control",
        action="store_true",
        help="ожидать провал: эмулятор в режиме UNAVAILABLE не должен исполнить",
    )
    args = parser.parse_args()

    if not check("app healthy", wait_for(f"{args.url}/actuator/health", args.wait)):
        raise SystemExit("стенд не поднят")
    check("emulator healthy", wait_for(f"{args.emulator}/actuator/health", args.wait))

    business_key = uuid.uuid4()
    run_tag = business_key.hex[:8]

    print("== эмулятор работает, app остановлен")
    status, raw = call(
        "POST",
        f"{args.url}/api/initiator/jobs",
        {
            "title": f"independence {run_tag}",
            "businessKey": str(business_key),
            "payload": {"kind": "independence", "run": run_tag},
        },
        user=INITIATOR,
    )
    if not check("задание создано", status == 201, f"HTTP {status} {raw[:200]}"):
        raise SystemExit("не удалось создать задание")
    job_id = json.loads(raw)["id"]

    state = wait_state(args.url, job_id, {"EXECUTED", "PERMANENT_ERROR", "ACTION_REQUIRED"})
    check(
        "исходная доставка завершилась до остановки app",
        state.get("internalState") == "EXECUTED",
        f"state={state.get('internalState')}",
    )

    if args.negative_control:
        check("режим UNAVAILABLE включён", scenario(args.emulator, business_key, "UNAVAILABLE"))
        journal_before = journal(args.emulator, business_key)
        check(
            "UNAVAILABLE включён до остановки app",
            journal_before.get("executedCount") == 1,
            f"executedCount={journal_before.get('executedCount')}",
        )

    stopped, output = compose(args.project_dir, "stop", "app")
    if not check("app остановлен", stopped == 0, output[-200:]):
        raise SystemExit("не удалось остановить app")
    check(
        "app действительно недоступен",
        not wait_for(f"{args.url}/actuator/health", 5),
    )

    status, raw = call(
        "POST",
        f"{args.emulator}/executions",
        {
            "businessKey": str(business_key),
            "deliveryId": str(uuid.uuid4()),
            "title": f"independence {run_tag}",
            "payload": {"kind": "independence", "run": run_tag},
        },
    )
    submit = json.loads(raw) if raw.startswith("{") else {}
    before = journal(args.emulator, business_key)
    if args.negative_control:
        check(
            "UNAVAILABLE: приём исполнения отвергнут с 503",
            status == 503,
            f"HTTP {status} {raw[:120]}",
        )
        check(
            "UNAVAILABLE: журнал не вырос",
            before.get("executedCount") == 1,
            f"executedCount={before.get('executedCount')}",
        )
    else:
        check(
            "эмулятор принял исполнение без app",
            status == 200,
            f"HTTP {status} {raw[:200]}",
        )
        check(
            "повтор по тому businessKey помечен дублем",
            submit.get("duplicate") is True,
            json.dumps(submit, ensure_ascii=False)[:200],
        )
        check(
            "эмулятор зафиксировал исполнение, пока app лежал",
            before.get("executedCount") == 1,
            f"executedCount={before.get('executedCount')}",
        )

    started, output = compose(args.project_dir, "start", "app")
    check("app запущен", started == 0, output[-200:])
    healthy_url = f"{args.url}/actuator/health"
    if not check("app healthy после перезапуска", wait_for(healthy_url, args.wait)):
        raise SystemExit("app не поднялся")

    after = wait_state(args.url, job_id, {"EXECUTED", "PERMANENT_ERROR", "ACTION_REQUIRED"})
    if args.negative_control:
        check(
            "UNAVAILABLE: задание осталось исполненным один раз без повторов",
            after.get("internalState") == "EXECUTED" and after.get("initiatorView") == "DONE",
            f"state={after.get('internalState')} view={after.get('initiatorView')}",
        )
    else:
        check(
            "задание исполнено ровно один раз",
            after.get("internalState") == "EXECUTED",
            f"state={after.get('internalState')}",
        )
        check(
            "витрина инициатора — DONE",
            after.get("initiatorView") == "DONE",
            f"view={after.get('initiatorView')}",
        )
        status, raw = call("GET", f"{args.url}/api/operator/jobs/{job_id}/reconcile", user=OPERATOR)
        report = json.loads(raw) if status == 200 else {}
        check("сверка отвечает 200", status == 200, f"HTTP {status}")
        check(
            "сверка видит одно исполнение в эмуляторе",
            report.get("executedByEmulator") == 1,
            json.dumps(report, ensure_ascii=False)[:200],
        )
        check(
            "результат получен ровно один раз",
            report.get("resultsReceived") == 1,
            json.dumps(report, ensure_ascii=False)[:200],
        )
        check("расхождения нет", report.get("divergence") is False)

    status, raw = call("GET", f"{args.url}/api/operator/divergences", user=OPERATOR)
    divergences = json.loads(raw) if status == 200 else {}
    mine = [d for d in divergences.get("divergences", []) if d.get("jobId") == job_id]
    check("в очередях расхождений моего задания нет", not mine, json.dumps(mine)[:200])

    if not args.negative_control:
        scenario(args.emulator, business_key, "NORMAL")

    print()
    if failures:
        print(f"ПРОВАЛЬЕНО проверок: {len(failures)} — {failures}")
        return 1
    print("Независимость эмулятора подтверждена.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
