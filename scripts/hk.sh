#!/usr/bin/env bash
# Обёртка над hk (git-хуки). Бинаря нет в реестре mise, поэтому он лежит в .tools/hk;
# если hk есть в PATH — используется он. Локальные линтеры hk ищет сам через mise/PATH.
set -euo pipefail
HK_BIN="${HK_BIN:-}"
if [ -z "$HK_BIN" ] && command -v hk >/dev/null 2>&1; then HK_BIN="$(command -v hk)"; fi
if [ -z "$HK_BIN" ] && [ -x .tools/hk ]; then HK_BIN="$PWD/.tools/hk"; fi
# Линтеры hk ищут себя в PATH. rumdl ставится из pip в .venv-tools, остальные
# (gitleaks, typos, shellcheck, hadolint) — из mise; в PATH они не попадают,
# поэтому их каталоги добавляются явно, чтобы hk находил бинарь по имени.
if [ -d .venv-tools/bin ]; then PATH="$PWD/.venv-tools/bin:$PATH"; fi
# google-java-format и lychee живут в .tools обёртками: готового бинаря 1.28.0
# на случай java < 17 нет, а musl-сборка lychee не стартует на arm64 macOS.
PATH="$PWD/.tools:$PATH"
if command -v mise >/dev/null 2>&1; then
  for tool in gitleaks typos shellcheck hadolint; do
    if tool_path="$(mise which "$tool" 2>/dev/null)"; then
      PATH="$(dirname "$tool_path"):$PATH"
    fi
  done
fi
export PATH
if [ -z "$HK_BIN" ]; then
  echo "hk нет: положить бинарь в .tools/hk (см. docs/quality-gates/GAPS.md)" >&2
  exit 0
fi
exec "$HK_BIN" "$@"
