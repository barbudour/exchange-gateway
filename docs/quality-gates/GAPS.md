# Журнал закрытия quality gates

Файл заведён 2026-12-04 как список «не внедрено» (`PLAN.md`, коммит `6bbdfbf`).
2026-12-05 пункты закрыты; ниже — что сделано, как проверено и что осталось
открытым. Команды, которые не стартуют на macOS, помечены как запускаемые в
`debian:bookworm-slim`. Главный вход — `scripts/check.sh`; локальные хуки —
`scripts/hk.sh`.

## Закрыто

Таблица исходных «не внедрено», каждый пункт с проверкой.

| Что | Чем закрыто | Проверка |
|---|---|---|
| `ty` | `.venv-tools` (`ty 1.2.0`), шаг в `scripts/check.sh` | `ty check` — exit 0 |
| `lychee` | `.tools/lychee` (обёртка → `.tools/lychee-bin`, 0.20.1), `lychee.toml` | `scripts/check-links.sh`: 17 Total / 13 OK / 0 Errors / 4 Excluded |
| `hk` | `hk 2.15.0` в `.tools/hk`, `hk.pkl`, `scripts/hk.sh` | `./scripts/hk.sh check --all`: 8/8 шагов ✔ |
| Error Prone | `app/build.gradle.kts`, `error_prone_core:2.36.0`, `should-stop=ifError=FLOW` | `./gradlew compileJava` |
| Spotless | `app/`, `emulator/` | `./gradlew spotlessCheck` |
| ArchUnit | `emulator/src/test/java/multitool/emulator/ArchitectureTest.java` | `./gradlew test` в `emulator/` |
| Knip | `web/`, `.tools/knip` | `npm run knip` — exit 0 |
| Oxlint + oxfmt | `.tools/oxlint` 1.96.0, `.tools/oxfmt` 0.81.x, `web/.oxfmtrc.json` | `npm run lint:oxlint -- --deny-warnings`, `npm run format:check` |
| `tsc --noEmit` в `check.sh` | шаг `npm run typecheck` | exit 0 |
| dependency-cruiser | `web/.dependency-cruiser.cjs` | `npm run arch` — exit 0 |
| Squawk | `.venv-tools` (`squawk-cli 2.74.0`), только новые миграции к `origin/main` | «Found 0 issues in 3 files» |
| `diff-cover` | JaCoCo (`app`) + lcov (`web`), `.venv-tools` | пороги в `scripts/check.sh` |
| CI-тесты | `.github/workflows/quality.yml`, джоб `tests` с сервисом `postgres:16-alpine` | job зелёный |
| StrykerJS | `web/stryker.config.mjs` | `npm run mutate`, score 73.08 % (порог `break: 50` пройден) |
| Betterleaks | нет в реестре mise (`mise ls-remote betterleaks` → «not found»), заменён `gitleaks 8.30.1` + `.gitleaks.toml` | правило срабатывает на внесённом секрете |
| OSV-Scanner локально | `.tools/osv-scanner` 1.9.2 | `./.tools/osv-scanner scan --recursive .` — 2 находки (см. открытое) |
| Playwright в CI | джоб `e2e`: compose, `npm ci --legacy-peer-deps`, chromium | job зелёный |
| Playwright-трассировки | артефакты `web/playwright-report/`, `web/test-results/` | артефакт скачивается из прогона |

## Открыто

1. **mutation score — частично закрыто.** Было 37.18 % (58 killed / 34 survived
   / 64 no coverage), стало 80.28 % по покрытому и 73.08 % общий
   (114 killed / 28 survived / 14 no coverage, 156 мутантов) при `break: 50` —
   `npm run mutate` порог проходит. Добавлены тесты
   `web/src/api/__tests__/client.test.ts` (27 кейсов): `request` (заголовки,
   `X-User`, `Content-Type`, query, ошибки 401/403/404/409/400/418, пустое и
   не-JSON тело), `duplicateSource`, `describeFailure`, `setUser`/`getCreds`.
   Остаток: 28 survived и 14 no coverage — в `web/src/lib/useAsync.ts`
   (флаги `alive` при размонтировании, инкремент `tick`) и в ветках
   `client.ts`, не достижимых без страниц. Следующие кандидаты —
   `web/src/components/StateBadge.tsx` (сопоставление статуса и цвета) и
   страницы `OperatorPage`/`InitiatorPage`; их мутанты чаще выживают
   из-за асинхронного рендера, а не из-за отсутствия тестов.
2. **Testcontainers.** В приложении оставлен opt-in хелпер
   `app/src/test/java/multitool/exchange/TestDatabase.java`: он поднимает
   `PostgreSQLContainer` только если `TEST_DB_URL` не задан. Основной путь —
   внешний PostgreSQL через `TEST_DB_URL`, он и проверяется в `check.sh` и CI.
   Fallback на этой машине не работает: Engine 29.7.2 отдаёт
   `APIVersion 1.55` (`docker version --format "server={{.Server.APIVersion}}"`),
   а docker-java 3.4.1 из кэша Gradle (`com.github.docker-java/docker-java-api`
   и `-transport-zerodep`, обе 3.4.1; их тянет `testcontainers:1.21.3`,
   `app/build.gradle.kts:26`) объявляет максимум 1.32 — провайдер падает с
   `client version 1.32 is too old` / `Could not find a valid Docker environment`.
   Проверено `./gradlew test --tests "*ReconcileTest*"` под
   `eclipse-temurin:23-jdk` с проброшенным `/var/run/docker.sock`.
   Закрывать после того, как docker-java поднимет версию API по умолчанию;
   до этого Testcontainers остаётся opt-in и на путь сборки не влияет.
3. **minimatch внутри `eslint@8`.** `npm audit` даёт 7 moderate через
   `eslint → file-entry-cache → flat-cache → rimraf → glob → minimatch@3.1.5`
   и `qs` в `typed-rest-client`. Это дерево линтера на npm 8-й ветки;
   исправление требует мажорного перехода на `eslint@9` (flat config,
   перевыпуск `.eslintrc`), что меняет весь набор линт-гейтов. Отложено
   сознательно: уязвимость затрагивает шаблоны глобов в dev-инструменте,
   не рантайм собранного приложения. Плановое закрытие — вместе с миграцией
   на ESLint 9.

Закрыто в этой итерации (было в «Открыто»):

- **minimatch 10.2.6 (GHSA-c859-jr93-m5j4, GHSA-g3hv-75wg-m249).** Обе
  уязвимости жили в дереве `@stryker-mutator/core@10.1.1`, который требует
  `minimatch ~10.2.4`; исправленных 10.x не выпущено, `fixAvailable: false`.
  Добавлен `overrides` в `web/package.json:50-52`:
  `"minimatch@>=7.0.0 <11.0.0": "^11.0.10"`. Проверено: `npm ls minimatch`
  даёт `11.0.10` под Stryker, `npm audit` больше не содержит minimatch,
  `npx stryker run` проходит (тогда 37.18 %, падал только на пороге
  `break: 50`, см. п. 1), `vitest` 15/15, `knip`, `oxlint`, `depcruise`,
  `tsc` — чисто.
  `npm ci --legacy-peer-deps` на чистой копии ставит 11.0.10 воспроизводимо.
- **README / sha256 архива сессий.** Пересобран `agent-sessions.tar.gz`,
  хеши в `README.md:15` и `README.md:221` совпадают с файлом:
  `b4c6bf575fdfcb59173a5d11dcec7850da5a395f2ca5fed6e1171668582a222e`.

## Тесты эмулятора

Изначально в `emulator` не было ни одного теста. Добавлены юнит-тесты
`ExecutionRepository`/`ExecutionController` и `ArchitectureTest` (ArchUnit);
`cd emulator && ./gradlew test` проходит на непустом наборе. Проверка эмулятора
живыми запросами — раздел «Живой прогон через compose» в `CONFORMANCE.md`.

## Ограничения принятых решений

1. **gitleaks вместо Betterleaks.** Betterleaks нет в реестре mise, внешнюю
   установку не делал. Встроенный конфиг gitleaks 8.30.1 пропускал AWS-ключи,
   GitHub-токены и PEM в тестовых файлах; в `.gitleaks.toml` свои правила: AWS,
   GitHub-токены, PEM, высокоэнтропийные присваивания.
2. **`[allowlist]` в `.gitleaks.toml` работает некорректно:** путь
   `agent-sessions/.*` глушит сканирование целиком. Allowlist убран; исключения
   держатся на `.gitignore` и отсутствии артефактов в исходниках.
3. **`\b` в регэкспах правил gitleaks не матчится** движком, который
   используется этой сборкой. Правила написаны без `\b`.
4. **`MD013` отключён** в `.rumdl.toml`: длинные строки в таблицах и русском
   тексте нормальны. Остальные правила на месте.
5. **`agent-sessions/` вне git.** Архив собирается `scripts/agent-archive.py`,
   сдаётся отдельно (`agent-sessions.tar.gz`).
6. **`commitlint` только для новых коммитов.** История до внедрения не
   переписывается — она часть сдачи.
7. **`hk` — удобство, не гейт.** Жёсткий гейт — `scripts/check.sh` и CI;
   локальные хуки можно обойти, CI — нет.
8. **Инструменты без сборки под macOS** (`google-java-format`, `lychee`)
   запускаются через обёртки в `.tools/`, которые внутри поднимают
   `debian:bookworm-slim` с `openjdk-17-jre-headless`. Флаг
   `--add-exports` для google-java-format нужен на JDK 17+; на старых JDK
   достаточно `-jar`.
9. **`shellcheck` доступен только через `scripts/hk.sh`** (mise-path); с чистого
   хоста команда не находится.
10. **Порт 5433 занят Homebrew PostgreSQL 18**, compose использует 15433;
    порты 8080/8081 на стенде заняты, приложение поднимается на 18080 и
    эмулятор на 18081.
11. **Gradle-задачи в `debian:bookworm-slim` не запускаются.** Обёртки для
    `google-java-format` и `lychee` живут в этом образе, но сам Gradle в нём
    не работает: `app/build.gradle.kts:10-11` требует тулчейн Java 23, а в
    bookworm есть только `openjdk-17-jre-headless` (пакета
    `openjdk-23-jdk-headless` нет). Проверено дебагом задачи
    `:dependencyInsight` в образе — она падает с `Cannot find a Java
    installation … matching {languageVersion=23}`. Gradle гонять под
    `eclipse-temurin:23-jdk`; bookworm оставить только для чистых JAR.

## Проверено, что падает

Ruff, rumdl, typos, shellcheck, hadolint, gitleaks, `agent-archive.py`,
commitlint — каждому вносил нарушение, видел non-zero, откатывал.

Playwright проверен падением: тест доступности нашёл селект фильтра состояний
без доступного имени (`select-name`), прогон упал с non-zero; после
`aria-label` — зелёный.

Playwright в полном прогоне `scripts/check.sh`: 16 тестов, `16 passed`
(в логе — строка `[16/16]`, шаг `== E2E интерфейса (Playwright)`). Перед этим
был реальный провал: `operator.spec.ts` искал строку через
`table.table tbody tr` и захватывал таблицу «Отчёт по подтверждённому
исполнению» на той же странице (`toHaveCount(1)` получал `Received: 2`);
локатор сужен до таблицы очереди — тест зелёный при `--repeat-each=2`.

## Решение по тестовой БД (2026-12-04)

Интеграционные тесты API работают на настоящем PostgreSQL, а не на H2:
`app/src/test/resources/application-test.yml`, профиль `test`, параметры
`TEST_DB_URL`/`TEST_DB_USER`/`TEST_DB_PASSWORD`. Локально — контейнер compose
(порт 15433); в CI — сервисный контейнер postgres. `TestDatabase` остаётся
резервным путём для окружений без внешней БД.
