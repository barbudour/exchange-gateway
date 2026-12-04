#!/usr/bin/env bash
# Единая точка проверок. Используется хуком и CI; код возврата — код первого упавшего шага.
set -euo pipefail

echo "== Ruff check"
python3 -m ruff check scripts
echo "== Ruff format"
python3 -m ruff format --check scripts

echo "== rumdl"
npx --yes rumdl check specs CONTEXT.md docs

echo "== typos"
typos .

echo "== shellcheck"
shellcheck scripts/*.sh

echo "== secrets (gitleaks)"
gitleaks dir . --config .gitleaks.toml --redact --exit-code 1 --no-banner

echo "== Dockerfile (hadolint)"
if [ -f Dockerfile ]; then hadolint Dockerfile; else echo "нет Dockerfile — пропуск"; fi

echo "== фронт (типы и линт)"
# Требует npm install в web/; без node_modules шаг пропускается, чтобы проверка
# работала в окружении без установленных фронтовых зависимостей.
if [ -d web/node_modules ]; then
  (cd web && npm run --silent typecheck && npm run --silent lint)
else
  echo "web/node_modules нет — пропуск (cd web && npm install)"
fi

echo "== сквозной сценарий на живом стенде (E2E)"
# Требует поднятый docker compose (app :8080, emulator :8081). Без него шаг пропускается,
# чтобы статическая проверка не падала в окружении без контейнеров.
if curl -fsS -m 3 "http://localhost:8080/actuator/health" >/dev/null 2>&1 \
  && curl -fsS -m 3 "http://localhost:8081/actuator/health" >/dev/null 2>&1; then
  python3 scripts/e2e.py
else
  echo "стенд не поднят — пропуск (docker compose up -d --build)"
fi

echo "== архив агентских сессий (сборка в temp)"
tmp="$(mktemp -d)"
# --project сравнивается дословно с каталогом запуска сессий: относительный "."
# молча даёт "сессий не найдено" и код 2.
python3 scripts/agent-archive.py --project "$PWD" --out "$tmp" >/dev/null
rm -rf "$tmp"

echo "OK"
