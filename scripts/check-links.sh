#!/usr/bin/env bash
# Проверка ссылок в документации через lychee.
# На macOS бинаря нет и в mise его нет; musl-сборка запускается в Debian-контейнере,
# т.к. Homebrew-сборка требует системные корневые сертификаты хоста.
# Локально: положить бинарь в .tools/lychee (или LYCHEE=<путь>). В CI — шаг через
# lycheeverse/lychee-action.
set -euo pipefail

LYCHEE="${LYCHEE:-.tools/lychee}"
TARGETS=('specs/**/*.md' 'docs/**/*.md' 'README.md' 'CONTEXT.md')

# В CI ставится lycheeverse/lychee-action, локальный бинарь нужен только вне его.
if [ "${GITHUB_ACTIONS:-}" = "true" ] && [ ! -x "$LYCHEE" ]; then
  echo "lychee ставит lychee-action — локальный бинарь не нужен, пропуск"
  exit 0
fi

if [ ! -x "$LYCHEE" ]; then
  echo "lychee нет ($LYCHEE) — пропуск (см. docs/quality-gates/GAPS.md)"
  exit 0
fi

# Бинарь musl под linux/aarch64: если он не запускается нативно, гоняем в Debian.
# В контейнере нет Homebrew-инструментов, поэтому считаем все ссылки одинаково.
if ! "$LYCHEE" --version >/dev/null 2>&1; then
  docker run --rm \
    -v "$PWD/$LYCHEE:/usr/local/bin/lychee:ro" \
    -v "$PWD":/repo:ro -w /repo debian:bookworm-slim \
    sh -c 'apt-get -qq update >/dev/null 2>&1 && apt-get -qq install -y ca-certificates >/dev/null 2>&1 && exec /usr/local/bin/lychee --config lychee.toml --no-progress "$@"' _ "${TARGETS[@]}"
else
  "$LYCHEE" --config lychee.toml --no-progress "${TARGETS[@]}"
fi
