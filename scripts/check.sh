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

echo "== архив агентских сессий (сборка в temp)"
tmp="$(mktemp -d)"
# --project сравнивается дословно с каталогом запуска сессий: относительный "."
# молча даёт "сессий не найдено" и код 2.
python3 scripts/agent-archive.py --project "$PWD" --out "$tmp" >/dev/null
rm -rf "$tmp"

echo "OK"
