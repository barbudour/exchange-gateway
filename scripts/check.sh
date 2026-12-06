#!/usr/bin/env bash
# Единая точка проверок. Используется хуком и CI; код возврата — код первого упавшего шага.
set -euo pipefail

echo "== Ruff check"
python3 -m ruff check scripts
echo "== Ruff format"
python3 -m ruff format --check scripts

echo "== типы Python (ty)"
# ty нет в реестре mise; ставится в локальный venv .venv-tools (см. GAPS.md).
# Без него шаг пропускается, чтобы проверка работала в чистом окружении.
if [ -x .venv-tools/bin/ty ]; then
  .venv-tools/bin/ty check scripts
else
  echo ".venv-tools/bin/ty нет — пропуск (python3 -m venv .venv-tools && .venv-tools/bin/pip install ty)"
fi

echo "== rumdl"
npx --yes rumdl check specs CONTEXT.md docs

echo "== typos"
# typos/gitleaks/shellcheck ставит mise; вне mise-окружения берём бинари из дерева инсталлов.
# Порядок поиска: PATH → .tools/<имя> (локальные бинари, имя файла равно имени бинаря) →
# дерево installs mise (в том числе вложенные версии вида shellcheck/0.12.0/shellcheck).
# Если бинаря нет нигде — шаг падает явной ошибкой, а не «command not found» на строке.
tool_bin() {
  local tool="$1" found
  if command -v "$tool" >/dev/null 2>&1; then
    return 0
  fi
  if [ -x ".tools/$tool" ]; then
    PATH="$PWD/.tools:$PATH"
    export PATH
    return 0
  fi
  found="$(find "$HOME/.local/share/mise/installs/$tool" -maxdepth 4 -name "$tool" -type f 2>/dev/null | head -1)"
  if [ -n "$found" ]; then
    case "$(dirname "$found")" in
      *:*) ;;
      *) PATH="$(dirname "$found"):$PATH" ;;
    esac
    export PATH
    return 0
  fi
  return 1
}
require_tool() {
  tool_bin "$1" || {
    echo "error: нет $1 — поставь mise (mise install) или положи бинарь в .tools/$1" >&2
    exit 1
  }
}
require_tool typos
typos .

echo "== shellcheck"
require_tool shellcheck
shellcheck scripts/*.sh

echo "== secrets (gitleaks)"
require_tool gitleaks
gitleaks dir . --config .gitleaks.toml --redact --exit-code 1 --no-banner

echo "== ссылки в документации (lychee)"
# На macOS бинаря нет и в mise его нет; musl-сборка гоняется в Debian-контейнере.
# Без .tools/lychee шаг пропускается, ошибки в ссылках валят сборку (exit 2).
./scripts/check-links.sh

echo "== Dockerfile (hadolint)"
if [ ! -f Dockerfile ]; then
  echo "нет Dockerfile — пропуск"
elif tool_bin hadolint; then
  hadolint Dockerfile
else
  echo "hadolint нет — пропуск (mise install или .tools/hadolint)"
fi

echo "== миграции Postgres (squawk)"
# Проверяются только миграции, ещё не попавшие в origin/main: историю не переписываем,
# а вычитка уже смёрженных файлов не имеет смысла (их не изменить).
if [ -x .venv-tools/bin/squawk ]; then
  base="${DIFF_COVER_BASE:-origin/main}"
  if git rev-parse --verify --quiet "$base" >/dev/null; then
    latest="$(git merge-base "$base" HEAD)"
    changed="$(git diff --name-only "$latest" -- 'app/src/main/resources/db/migration/*.sql')"
    if [ -n "$changed" ]; then
      # Правила, которые к текущей схеме неприменимы: DDL идёт через Flyway на пустой БД,
      # партиционирования и многомиллионных таблиц нет, локи не конкурируют с трафиком.
      # shellcheck disable=SC2086  # список файлов должен разбиться на аргументы
      .venv-tools/bin/squawk \
        --exclude=prefer-robust-stmts,require-concurrent-index-creation,prefer-bigint-over-int,ban-drop-constraint,constraint-missing-not-valid,require-concurrent-index-deletion,require-statement-timeout,require-lock-timeout \
        $changed
    else
      echo "нет новых миграций — пропуск"
    fi
  else
    echo "нет ветки $base — пропуск"
  fi
else
  echo "нет .venv-tools/bin/squawk — пропуск"
fi

# mise.toml закрепляет node = "24": в чистой оболочке PATH может вести на другую версию
# (node 23 не поддерживается dependency-cruiser). Берём нужную версию из дерева mise.
node_cfg="$(sed -n 's/^node *= *"\(.*\)"/\1/p' mise.toml 2>/dev/null | head -1)"
node_major="$(node -v 2>/dev/null | sed 's/^v\([0-9]*\).*/\1/')"
if [ -n "$node_cfg" ] && [ "$node_cfg" != "$node_major" ]; then
  # В дереве mise бинарь лежит и в <версии>/bin/node, и в <точная-версия>/bin/node:
  # берём известные места, а find оставлен для вложенных установок.
  node_found=""
  for candidate in "$HOME/.local/share/mise/installs/node/$node_cfg/bin/node" \
    "$HOME/.local/share/mise/installs/node/$node_cfg"/*/bin/node; do
    if [ -f "$candidate" ]; then
      node_found="$candidate"
      break
    fi
  done
  if [ -z "$node_found" ]; then
    node_found="$(find "$HOME/.local/share/mise/installs/node/$node_cfg" \
      -type f -path '*/bin/node' 2>/dev/null | head -1)"
  fi
  if [ -n "$node_found" ]; then
    PATH="$(dirname "$node_found"):$PATH"
    export PATH
    echo "node $(node -v) из дерева mise (mise.toml: $node_cfg)"
  fi
fi

echo "== фронт (типы, линт, формат, мёртвый код, слои, мутации)"
# Все инструменты — локальные devDependencies в web/ (npm install). Без node_modules
# шаг пропускается, чтобы проверка работала в окружении без фронтовых зависимостей.
# - typecheck     tsc --noEmit (типы)
# - lint:oxlint   oxlint --deny-warnings (быстрый линт, Rust-движок)
# - format:check  oxfmt --check (форматирование)
# - knip          неиспользуемые файлы/экспорты/зависимости
# - arch          dependency-cruiser: цикл, слои, висячие файлы
# - mutate        StrykerJS: осмысленность тестов; медленный, поэтому по
#                 умолчанию только предупреждением (MUTATE=1 — валит сборку)
if [ -d web/node_modules ]; then
  (cd web && npm run --silent typecheck)
  (cd web && npm run --silent lint:oxlint)
  (cd web && npm run --silent format:check)
  (cd web && npm run --silent knip)
  (cd web && npm run --silent arch)
  if [ "${MUTATE:-0}" = "1" ]; then
    (cd web && npm run --silent mutate)
  else
    (cd web && npm run --silent mutate || echo "мутационный балл ниже порога — предупреждение (MUTATE=1 для провала)")
  fi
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

echo "== E2E интерфейса (Playwright)"
# Playwright — единственный тестовый инструмент фронта: браузерные сценарии плюс
# проверка доступности через axe. Требует node_modules, установленные браузеры
# (~/Library/Caches/ms-playwright) и поднятый стенд на :8080. Без любого из них шаг
# пропускается, чтобы статическая проверка не падала в окружении без контейнеров.
if [ -d web/node_modules ] && [ -d "$HOME/Library/Caches/ms-playwright" ] \
  && curl -fsS -m 3 "http://localhost:8080/" >/dev/null 2>&1; then
  (cd web && npx playwright test --reporter=line)
else
  echo "нет node_modules, браузеров Playwright или стенда — пропуск (cd web && npx playwright install)"
fi

echo "== покрытие изменённых строк Java (diff-cover)"
# jacoco пишет XML из тестов app (нужен TEST_DB_URL), diff-cover сравнивает с origin/main
# или веткой из DIFF_COVER_BASE. Без отчёта или инструмента шаг пропускается.
if [ -x .venv-tools/bin/diff-cover ] && [ -f app/build/reports/jacoco/test/jacocoTestReport.xml ]; then
  .venv-tools/bin/diff-cover app/build/reports/jacoco/test/jacocoTestReport.xml \
    --compare-branch "${DIFF_COVER_BASE:-origin/main}" --fail-under "${DIFF_COVER_FAIL_UNDER:-0}"
else
  echo "нет .venv-tools/bin/diff-cover или jacoco-отчёта — пропуск (cd app && ./gradlew test jacocoTestReport)"
fi

echo "== архив агентских сессий (сборка в temp)"
tmp="$(mktemp -d)"
# --project сравнивается дословно с каталогом запуска сессий: относительный "."
# молча даёт "сессий не найдено" и код 2.
python3 scripts/agent-archive.py --project "$PWD" --out "$tmp" >/dev/null
rm -rf "$tmp"

echo "OK"
