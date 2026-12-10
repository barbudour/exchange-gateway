# План внедрения Dev Quality Gates

Источник: <https://github.com/mokevnin/dev-quality-gates> (`docs/adopt.md`, шаги 1–8).
Решение по стеку: Gradle + Flyway, `agent-sessions/` вне git, шлюзы сначала на существующем.

## 1. Что есть сейчас

- Языки: Python (сборщик архива), Markdown (`CONTEXT.md`, `specs/`, ADR), shell нет.
- Кода Java/Spring и React/TS пока нет — только спецификация (`specs/0001-obmen-zadaniyami.md`).
- `mise` установлен (2025.1.9), `pnpm` 10.29.2, Node 24, JDK 23, PostgreSQL 16, Docker.
- `hk`, `hadolint`, `squawk`, `typos`, `lychee`, `rumdl`, `osv-scanner`, `betterleaks`, `diff-cover`, `shellcheck`, `gradle` — **не установлены**.
- Git-хуков нет, CI нет, `AGENTS.md` нет.
- Проблема: `agent-sessions/` (сгенерированный архив, ~65 КБ) закоммичен — артефакт, не исходник.

## 2. Выбор и обоснование

| Категория | Инструм. | Почему | Что заменяет | Файлы | Ограничение |
|---|---|---|---|---|---|
| Toolchain | mise | уже используется, ставит остальные | — | `mise.toml` | версия старая, обновить |
| Python линт | Ruff | есть в рекомендациях; для `scripts/` | Flake8+isort+Black | `ruff.toml` | — |
| Python формат | Ruff format | тот же инструмент | Black | `ruff.toml` | — |
| Python типы | ty | рекомендация; для `scripts/` | mypy | `ty.toml` | молодой, нужен fallback |
| Python зависимости | deptry | рекомендация | — | CI | проект не библиотека |
| Markdown | rumdl | `specs/`, `CONTEXT.md`, ADR | markdownlint | `.rumdl.toml` | — |
| Ссылки | lychee | ссылки в спеках и ADR | — | `lychee.toml` | нужен сеть |
| Опечатки | typos | русский+англ. словарь | — | `_typos.toml` | словарь `ru` включить |
| Секреты | Betterleaks | рекомендация | Gitleaks | `.gitleaks.toml` | нет обязательных требований к live-валидации |
| Java линт | Error Prone | рекомендация, на компиляторе | Checkstyle | `build.gradle` | NullAway требует аннотаций |
| Java формат | Spotless | рекомендация | — | `build.gradle` | `spotlessCheck` в CI |
| Java архитектура | ArchUnit | рекомендация | — | тест | пишется кодом |
| Zip | Knip | рекомендация | — | — | Java-проект; пока не применимо |
| Dockerfile | Hadolint | рекомендация | — | CI | Dockerfile ещё нет |
| SQL миграции | Squawk | рекомендация | — | CI | нужны миграции Flyway |
| Уязвимости | OSV-Scanner | рекомендация | — | CI + расписание | нужен lockfile |
| Зависимости | Renovate | рекомендация | — | `renovate.json` | — |
| Покрытие | diff-cover | любой стек | — | CI | JaCoCo/lcov |
| Хуки | hk | рекомендация | husky | `hk.pkl` | шаги для Java проверить |
| Коммиты | commitlint | рекомендация | — | `hk.pkl` | текущие коммиты не comply |
| Agent-конфиг | agnix | рекомендация | — | CI | нужен `AGENTS.md` |

### Не берём и почему

- **Stylelint**: CSS вне компонентов пока нет (при Tailwind вернёмся).
- **axe-core**: нужен Playwright/Playwright-тесты — это отдельная работа по UI, не линтер.
- **size-limit**: нет бандла до сборки SPA.
- **jactionlint**: workflow появятся вместе с CI, добавим после первого.
- **Checkov/Trivy**: в разделе «Under review», не рекомендации.
- **StrykerJS**: дорого по времени, только на изменённых файлах, позже (после первых тестов).

## 3. Три уровня

- **Hук (pre-commit)**: только staged — формат, секреты, опечатки.
- **Push**: линтеры и проверки проекта (Python, Markdown, ссылки).
- **CI**: всё плюс уязвимости и зависимости по расписанию.

Один агрегатный `check` (скрипт `scripts/check.sh` или `mise run check`) и один `fix`, CI вызывает тот же.

## 4. Что изменится в репозитории

1. `.gitignore`: `agent-sessions/`, `.DS_Store`, `*.db`, `*.log`, `node_modules/`, `.gradle/`, `build/`, `target/`.
2. Убрать `agent-sessions/` из индекса (артефакт; `agent-sessions.tar.gz` оставить вне git или тоже удалить — артефакт сдачи).
3. `mise.toml` с версиями и задачами.
4. Конфиги: `ruff.toml`, `.rumdl.toml`, `lychee.toml`, `_typos.toml`, `.gitleaks.toml`, `hk.pkl`, `commitlint.config.js`.
5. `AGENTS.md`: правила «команда `mise run check` должна проходить», «сгенерированные файлы не редактируются», «линт не отключается ради прохождения».
6. CI: `.github/workflows/quality.yml` (полный `check`) + `.github/workflows/security.yml` (OSV по расписанию).
7. Baseline: `typos` и `lychee` на существующем тексте — сначала прогнать, по правилам baseline, не отключать.

## 5. Порядок

1. Сначала шлюзы на существующем: Ruff + ty для `scripts/`, rumdl/lychee/typos для `specs/`/`CONTEXT.md`/ADR, Betterleaks.
2. Затем каркас Java/Gradle и подключение Error Prone, Spotless, ArchUnit; React/TS появятся с кодом.
3. Затем Dockerfile (Hadolint), Flyway (Squawk).
4. Всё — один `check`; CI и хук используют один скрипт.

## 6. Проверка, что каждый шлюз умеет падать

Для каждого: испортить файл на scratch-ветке, прогнать `check`, увидеть non-zero, откатить, записать в отчёт. Без этого шлюз не считается настроенным.

## 7. Открытые вопросы

- `commitlint`: текущие коммиты (`baseline: ...`, `specs: ...`) не по Conventional Commits. Переписать нельзя — история сдаётся. Правило брать только для новых коммитов (hook) и не гонять по истории.
- `ty`: если не подходит под наши скрипты, оставить только Ruff и зафиксировать доработку.
- `agent-sessions.tar.gz`: отдельный артефакт, хранится вне git (`submission/`, в `.gitignore`).
