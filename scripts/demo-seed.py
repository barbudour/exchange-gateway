#!/usr/bin/env python3
"""Демо-данные и нагрузочная проверка обмена заданиями.

Создаёт N заданий через публичный API инициатора (POST /api/initiator/jobs),
параллельно из нескольких пользователей, и печатает сводку по кодам ответа.
Заголовок пользователя передаётся как X-User; демо-пользователь инициатора
берётся из migrations (ivan), но скрипт не завязан на него.

Использование:
  python3 scripts/demo-seed.py --url http://localhost:8080 --count 5000 --users 20
  python3 scripts/demo-seed.py --url http://localhost:8080 --check-only
"""

import argparse
import json
import sys
import threading
import time
import urllib.error
import urllib.request
from collections import Counter

DEFAULT_USER = "ivan"
OPERATOR = "ops"


def post(url, body, user, timeout=30):
    data = json.dumps(body).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=data,
        method="POST",
        headers={"Content-Type": "application/json", "X-User": user},
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, resp.read().decode("utf-8")
    except urllib.error.HTTPError as exc:
        return exc.code, exc.read().decode("utf-8")
    except (urllib.error.URLError, TimeoutError) as exc:
        return 0, str(exc)


def get(url, user, timeout=30):
    req = urllib.request.Request(url, headers={"X-User": user})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, resp.read().decode("utf-8")
    except urllib.error.HTTPError as exc:
        return exc.code, exc.read().decode("utf-8")
    except (urllib.error.URLError, TimeoutError) as exc:
        return 0, str(exc)


def seed(args):
    counters = Counter()
    errors = []
    lock = threading.Lock()
    per_user = args.count // args.users
    remainder = args.count % args.users
    stamp = int(time.time())

    def worker(user_idx):
        limit = per_user + (1 if user_idx < remainder else 0)
        user = args.user
        for i in range(limit):
            seq = user_idx * per_user + i
            body = {
                "title": f"Демо-задание {stamp}-{user_idx}-{i}",
                "payload": {"seq": seq, "batch": stamp, "kind": "demo"},
            }
            status, text = post(f"{args.url}/api/initiator/jobs", body, user, args.timeout)
            with lock:
                counters[status] += 1
                if status not in (201,) and len(errors) < 5:
                    errors.append(f"{status}: {text[:200]}")

    started = time.time()
    threads = [threading.Thread(target=worker, args=(n,)) for n in range(args.users)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    elapsed = time.time() - started

    print(f"создано за {elapsed:.1f} c, параллельных пользователей: {args.users}")
    for status in sorted(counters):
        print(f"  HTTP {status}: {counters[status]}")
    if errors:
        print("примеры ошибок:")
        for e in errors:
            print("  " + e)
    return counters, elapsed


def check(args):
    status, text = get(f"{args.url}/api/initiator/jobs", args.user, args.timeout)
    print(f"список заданий инициатора: HTTP {status}")
    if status != 200:
        print(text[:500])
        return False
    total = len(json.loads(text))
    print(f"  заданий у инициатора: {total}")

    status, text = get(f"{args.url}/api/operator/report", OPERATOR, args.timeout)
    print(f"отчёт оператора: HTTP {status}")
    if status != 200:
        print(text[:500])
        return False
    report = json.loads(text)
    executed = len(report.get("executed", []))
    declared = len(report.get("declaredNotConfirmed", []))
    print(f"  подтверждено исполнением: {executed}")
    print(f"  объявлено без подтверждения: {declared}")
    return True


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", default="http://localhost:8080", help="адрес приложения")
    parser.add_argument("--count", type=int, default=5000, help="сколько заданий создать")
    parser.add_argument("--users", type=int, default=20, help="параллельных пользователей")
    parser.add_argument("--user", default=DEFAULT_USER, help="X-User инициатора")
    parser.add_argument("--timeout", type=int, default=30, help="таймаут запроса, с")
    parser.add_argument("--check-only", action="store_true", help="только снять текущие счётчики")
    args = parser.parse_args()

    if not args.check_only:
        counters, _ = seed(args)
        failed = sum(v for k, v in counters.items() if k != 201)
        print(f"ошибок: {failed}")
    ok = check(args)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
