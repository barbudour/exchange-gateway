# Соответствие кода ADR 0001–0003 и вводным D01–D08

Журнал состояния: расхождения, отмеченные «исправлено», закрыты правкой кода (коммит см. `git log`); статусы ниже отражают проверенное состояние после правки. Каждая строка подтверждается `grep -n` по указанной строке файла.

Статусы:

- **соответствует** — реализация подтверждена чтением кода по указанной строке.
- **расхождение** — реализация есть, но отклоняется от ADR/вводной (номер — в разделе «Расхождения»).
- **не реализовано** — требуемого поведения нет в коде.
- **не проверено** — утверждение нельзя подтвердить этим аудитом (нужен прогон).

## 1. ADR 0001 — два идентификатора

| Требование ADR | Ссылка в ADR | Где в коде | Статус |
| --- | --- | --- | --- |
| `business_key` создаётся один раз и не меняется | `docs/adr/0001-two-identifiers.md:15` | `app/src/main/resources/db/migration/V1__initial.sql:4` (`business_key uuid NOT NULL UNIQUE`), `app/src/main/java/multitool/exchange/domain/Job.java:110` (`applyContentEdit` не трогает ключ) | соответствует |
| `delivery_id` новый на каждую отправку | `docs/adr/0001-two-identifiers.md:16` | `app/src/main/java/multitool/exchange/exchange/ExchangeService.java:82` (`UUID.randomUUID()` на попытку), `app/src/main/resources/db/migration/V1__initial.sql:29` (`delivery_id uuid NOT NULL UNIQUE`) | соответствует |
| Тот же `delivery_id` при доотправке после падения процесса | `docs/adr/0001-two-identifiers.md:18` | `app/src/main/java/multitool/exchange/exchange/ExchangeService.java:84-91`: попытка в состоянии `SENDING` переиспользуется вместе со своим `deliveryId`, новая создаётся только если такой нет | **исправлено #5** |
| Дедупликация исполнения по `business_key` во внешней системе | `docs/adr/0001-two-identifiers.md:24` | `emulator/src/main/java/multitool/emulator/api/ExecutionController.java:71-78` (`findByBusinessKey`, ответ `duplicate=true`) | соответствует |
| Схема: задания + попытки, раздвоение в модели | `docs/adr/0001-two-identifiers.md:24` | `app/src/main/resources/db/migration/V1__initial.sql:3-22` (`job`), `:24-38` (`delivery_attempt` с FK) | соответствует |
| `business_key` в контракте внешней системы | `docs/adr/0001-two-identifiers.md:25` | `app/src/main/java/multitool/exchange/exchange/ExchangeService.java:86-89` (`submit(businessKey, deliveryId, …)`) | соответствует |
| Правка содержания сохраняет `business_key` | `docs/adr/0001-two-identifiers.md:20` | `app/src/main/java/multitool/exchange/domain/Job.java:110-116`; тест `app/src/test/java/multitool/exchange/domain/JobTransitionsTest.java:94` | соответствует |

## 2. ADR 0002 — две оси статуса

| Требование ADR | Ссылка в ADR | Где в коде | Статус |
| --- | --- | --- | --- |
| Шесть значений `internal_state` | `docs/adr/0002-two-status-axes.md:16` | `app/src/main/java/multitool/exchange/domain/InternalState.java:5-10` | соответствует |
| Подтверждённое исполнение → `EXECUTED` | `docs/adr/0002-two-status-axes.md:16` | `JobTransitions.confirmExecution` (`app/src/main/java/multitool/exchange/domain/Job.java:121` + `moveTo`), вызывается из `app/src/main/java/multitool/exchange/exchange/ExchangeService.java:170` | соответствует |
| Заявление оператора → `DECLARED_BY_OPERATOR`, не `EXECUTED` | `docs/adr/0002-two-status-axes.md:16` | `OperatorController.declare` (`app/src/main/java/multitool/exchange/api/OperatorController.java:203`), `JobTransitions.declareByOperator` | соответствует |
| Отказ по содержанию → `ACTION_REQUIRED` | `docs/adr/0002-two-status-axes.md:16` | `JobTransitions.markContentRejected`, вызовы `app/src/main/java/multitool/exchange/exchange/ExchangeService.java:105`, `:168` | соответствует |
| Долгий сбой без автоповтора не превращается в терминал (автоповтор без лимита) | `docs/adr/0002-two-status-axes.md:16` | `app/src/main/java/multitool/exchange/exchange/ExchangeService.java:109-119` (`>=500` или `0` → `TEMPORARY`); `app/src/main/java/multitool/exchange/outbox/DeliveryWorker.java:29-53` — в выборку входят `ACCEPTED`, `IN_PROCESS` и `PERMANENT_ERROR`, отправка только пока `errorKind = TEMPORARY` (`MALFORMED` автоматически не повторяется) | **исправлено #9** |
| Витрина: подтверждение получения → «Выполнено» | `docs/adr/0002-two-status-axes.md:18` | `app/src/main/java/multitool/exchange/domain/Views.java:14-16` — `ACCEPTED, IN_PROCESS -> DONE` (D02: «Выполнено» по подтверждению получения) | **исправлено #4** |
| Витрина не выдумывает исполнение: `DECLARED_BY_OPERATOR` не «Выполнено» | `docs/adr/0002-two-status-axes.md:18`, `:28` (D06) | `app/src/main/java/multitool/exchange/domain/Views.java:10-11` — `EXECUTED -> DONE`, `DECLARED_BY_OPERATOR -> AWAITING_RESULT`; `InitiatorView.AWAITING_RESULT` | **исправлено #2** |
| Пометка «результат подтверждён» только при `EXECUTED` | `docs/adr/0002-two-status-axes.md:18` | `app/src/main/java/multitool/exchange/api/InitiatorController.java:131` — `resultConfirmed = internalState == EXECUTED`; при `AWAITING_RESULT` витрина DONE не показывает | **исправлено #2** |
| Отчёт и сверка — только по `internal_state` | `docs/adr/0002-two-status-axes.md:20` | `app/src/main/java/multitool/exchange/api/ReportController.java:39` (фильтр `InternalState.EXECUTED`), `:51` (`DECLARED_BY_OPERATOR` в отдельной колонке), `app/src/main/java/multitool/exchange/exchange/ExchangeService.java:209-223` | соответствует |
| Реальный результат после `DECLARED_BY_OPERATOR` → `EXECUTED`, заявление остаётся в истории | `docs/adr/0002-two-status-axes.md:22` | `app/src/main/java/multitool/exchange/exchange/ExchangeService.java:169` (`confirmExecution` поверх `DECLARED_BY_OPERATOR`), таблица `operator_declaration` не удаляется (`app/src/main/resources/db/migration/V1__initial.sql:72-82`); тест `app/src/test/java/multitool/exchange/domain/JobTransitionsTest.java:48` | соответствует |
| В отчёте по выполненным — кто и когда подтвердил, `business_key`, результат, `accepted_seqn` | `docs/adr/0002-two-status-axes.md:26` | `app/src/main/java/multitool/exchange/api/ReportController.java:66-90` (`row`): `confirmedBy`/`confirmedAt` — из последнего события `RESULT_APPLIED` (fallback `system`/`timeUpdated`), `acceptedSeqn`, `resultStatus`, `businessKey` | **исправлено #7** |

## 3. ADR 0003 — эмулятор как источник правды

| Требование ADR | Ссылка в ADR | Где в коде | Статус |
| --- | --- | --- | --- |
| Отдельный процесс и отдельная схема PostgreSQL | `docs/adr/0003-emulator-source-of-truth.md:11`, `:23` | `compose.yaml` (сервисы `postgres`, `app`, `emulator`), отдельный `emulator/src/main/resources/db/migration/V1__executions.sql` | соответствует |
| При приёме задания пишется запись с `business_key`, `delivery_id`, временем | `docs/adr/0003-emulator-source-of-truth.md:13` | `emulator/src/main/java/multitool/emulator/api/ExecutionController.java:80-83` (`Execution.received(...)` → `executions.save`) | соответствует |
| При исполнении пишется факт и `accepted_seqn` | `docs/adr/0003-emulator-source-of-truth.md:14` | `emulator/src/main/java/multitool/emulator/api/ExecutionController.java:89-92` (`executed` + `ResultOutbox.of(... "EXECUTED" ...)`) | соответствует |
| Журнал отдаётся через API, основное приложение только читает | `docs/adr/0003-emulator-source-of-truth.md:15` | `emulator/src/main/java/multitool/emulator/api/ExecutionController.java:123-146` (`GET /executions`), клиент `app/src/main/java/multitool/exchange/exchange/EmulatorClient.java:68` | соответствует |
| Сверка сравнивает три числа по `business_key` | `docs/adr/0003-emulator-source-of-truth.md:17` | `emulator/src/main/java/multitool/emulator/api/ExecutionController.java:132-143` отдаёт `executedCount` (записи в состоянии `EXECUTED`); `app/src/main/java/multitool/exchange/exchange/ExchangeService.java:224-226` читает именно его (fallback `-1`) | **исправлено #1** |
| Расхождение не исправляется автоматически, но остаётся след | `docs/adr/0003-emulator-source-of-truth.md:17` | `app/src/main/java/multitool/exchange/exchange/ExchangeService.java:229-238` — состояние задания не меняется, при `divergence` пишется событие `RECONCILED` с обоими числами | **исправлено #10** |
| Порядок применения результатов — по последнему пришедшему (D04) | `docs/adr/0005-received-order-and-rejected-precedence.md` | `app/src/main/java/multitool/exchange/exchange/ExchangeService.java` (`received_at` + `incomingSeq`), `app/src/main/resources/db/migration/V3__inbound_result_seq_not_unique.sql` | **исправлено #3** (ADR 0003 в части порядка замещён) |
| Сценарии репродуцируются состоянием эмулятора, а не флагами приложения | `docs/adr/0003-emulator-source-of-truth.md:24` | `emulator/src/main/java/multitool/emulator/api/ExecutionController.java:61-67`, `:81`, `:94` (`NORMAL/UNAVAILABLE/DELAY/CONTENT_REJECT/LOSE_RESPONSE_AFTER_EXECUTION`) | соответствует |
| Тест независимости: журнал эмулятора при остановленном `app` | `docs/adr/0003-emulator-source-of-truth.md:25` | `scripts/independence-check.py` — `docker compose stop app`, `POST /executions` в обход приложения, `docker compose start app`, затем сверка | соответствует |

## 4. Маппинг вводных D01–D08

| № | Требование (кратко) | Реализация | Статус |
| --- | --- | --- | --- |
| D01 | Понятно, требуется ли действие инициатора; двойное нажатие не создаёт дубль молча | `app/src/main/java/multitool/exchange/api/InitiatorController.java:63-73` (окно 30 c, `confirmDuplicate`), `:128-136` (витрина) | соответствует |
| D02 | «Выполнено» по факту получения; в отчёт — только реальный результат | витрина: `app/src/main/java/multitool/exchange/domain/Views.java:14-16`; отчёт: `app/src/main/java/multitool/exchange/api/ReportController.java:39` (только `EXECUTED`) | соответствует |
| D03 | Получение ≠ исполнение; ответ может потеряться после исполнения; повтор не исполняет дважды | `emulator/src/main/java/multitool/emulator/api/ExecutionController.java:71-78` (дедуп по `business_key`), `:94-97` (`LOSE_RESPONSE_AFTER_EXECUTION` → 504 после записи исполнения) | соответствует |
| D04 | Новый идентификатор на каждый повтор; последнее пришедшее — актуальное | `app/src/main/java/multitool/exchange/exchange/ExchangeService.java:84-91` (новый `delivery_id` на новую попытку, прежний у незавершённой), `applyResult` (порядок по `received_at`, отказ снимает подтверждение) | **исправлено #3** (ADR 0005) |
| D05 | Автоповтор временных ошибок без лимита; ручной повтор; понятная история; разбор неразбираемого и отказ по содержанию | `app/src/main/java/multitool/exchange/outbox/DeliveryWorker.java:29-53`, `app/src/main/java/multitool/exchange/api/OperatorController.java:152-166` (retry), `app/src/main/java/multitool/exchange/exchange/ExchangeService.java:104-124` (`422`→`ACTION_REQUIRED`, прочее→`PERMANENT_ERROR`), история `app/src/main/java/multitool/exchange/api/InitiatorController.java:112-146` | соответствует |
| D06 | Одна кнопка «Считать выполненным»; внутреннее состояние честное; действия объяснимы | `app/src/main/java/multitool/exchange/api/OperatorController.java:171-209`, `JobTransitions.declareByOperator`, `app/src/main/resources/db/migration/V1__initial.sql:72-82` | соответствует по состоянию; витрина — см. #2 |
| D07 | Задание не теряется при недоступности и перезапуске; сопоставление двух систем; роли не смешиваются | `app/src/main/resources/db/migration/V1__initial.sql:3-22` (персистентность), `app/src/main/java/multitool/exchange/api/OperatorController.java:211-221` (`reconcile`), `Roles`/`requireOperator` и `app/src/main/java/multitool/exchange/api/InitiatorController.java:69-75` | соответствует; поведение при рестарте в этом аудите не воспроизводилось |
| D08 | Отдельный локальный эмулятор с сохраняемым состоянием, четыре сценария, независимая проверка числа исполнений | `emulator/src/main/java/multitool/emulator/api/ExecutionController.java:61-97`, `:123-146`; `reconcile` `app/src/main/java/multitool/exchange/exchange/ExchangeService.java:217-243` | соответствует |

## 5. Что исправлено и что осталось

### Исправлено правкой кода

| # | Что было | Что сделано | Где |
| --- | --- | --- | --- |
| #1 | `reconcile` сравнивал число записей журнала, а не число исполнений | эмулятор отдаёт `executedCount` (записи `state = EXECUTED`, `0` для пустого журнала), сверка читает этот ключ, fallback `-1` | `emulator/src/main/java/multitool/emulator/api/ExecutionController.java:132-143`, `app/src/main/java/multitool/exchange/exchange/ExchangeService.java:222-228` |
| #2 | инициатор видел «Выполнено» при `DECLARED_BY_OPERATOR` | добавлен `InitiatorView.AWAITING_RESULT`; `resultConfirmed` = `internalState == EXECUTED` | `app/src/main/java/multitool/exchange/domain/Views.java:10-11`, `app/src/main/java/multitool/exchange/domain/InitiatorView.java`, `app/src/main/java/multitool/exchange/api/InitiatorController.java:131` |
| #4 | витрина показывала «Отправляется» после подтверждения получения | `ACCEPTED`/`IN_PROCESS` → `DONE` (буквальное D02), комментарий со ссылкой на вводную | `app/src/main/java/multitool/exchange/domain/Views.java:14-16` |
| #5 | доотправка всегда создавала новый `delivery_id` | попытка в `SENDING` переиспользуется вместе с `deliveryId` | `app/src/main/java/multitool/exchange/exchange/ExchangeService.java:84-91` |
| #7 | в отчёте `confirmedBy` был захардкожен, не было `confirmedAt`, `accepted_seqn`, результата | строка отчёта собирается в `row(Job)` из последнего `RESULT_APPLIED` и `inbound_result` | `app/src/main/java/multitool/exchange/api/ReportController.java:66-90` |
| #9 | задание из `PERMANENT_ERROR` не попадало в автоповтор даже при временной ошибке | `PERMANENT_ERROR` добавлен в выборку, отправка только при `errorKind = TEMPORARY` (`MALFORMED` не повторяется автоматически) | `app/src/main/java/multitool/exchange/outbox/DeliveryWorker.java:29-53` |
| #10 | `RECONCILED` объявлен, но не писался | при `divergence` пишется событие с обоими числами, состояние задания не меняется | `app/src/main/java/multitool/exchange/exchange/ExchangeService.java:229-238` |

### Закрытые разборы (ранее открытые)

**#3 — закрыто: порядок задаёт время приёма, а не `accepted_seqn`.** `input_data/04-system-integration.md:29`: «Последнее пришедшее сообщение всегда должно считаться актуальным, даже если оно создано раньше уже обработанного» и «последний отказ приоритетнее предыдущего исполнения». Прежнее решение (ADR 0003) строило порядок по `accepted_seqn` эмулятора, то есть по счётчику источника, а не по факту прихода в наше приложение, — это и было расхождением.

Заменяющая трактовка — `docs/adr/0005-received-order-and-rejected-precedence.md` (ADR 0003 в части порядка не переписан, а явно замещён; роль эмулятора как источника правды и сверка по трём числам не меняются).

Реализация:

- порядок — `received_at` в момент приёма: применяется результат, чей `received_at` позже уже записанного (`app/src/main/java/multitool/exchange/exchange/ExchangeService.java`, `findTopByJobIdOrderByReceivedAtDescIdDesc`);
- монотонность приёма — общий `AtomicLong incomingSeq` и `receivedAt = now.plusNanos(order)` в `ingestResults`, поэтому порядок не зависит от разрешения и откатов системных часов;
- `accepted_seqn` сохранён в записи результата, но порядок по нему не строится — он трассировочный;
- поздний приход не теряется молча: пишется `RESULT_LATE`, исход `LATE`, состояние задание не меняет;
- пришедший последним отказ снимает ранее подтверждённое исполнение: `JobTransitions.withdrawExecution` (`EXECUTED → IN_PROCESS`, `resultConfirmed = false`, витрина пересчитывается), событие `RESULT_APPLIED` пишет `status`;
- повторная доставка того же результата отсекается прикладным правилом (`findByJobIdAndAcceptedSeqnAndStatus` → исход `IGNORED`), а не ограничением БД.

Миграция `app/src/main/resources/db/migration/V3__inbound_result_seq_not_unique.sql` ослабляет `inbound_result_seq_idx` до обычного индекса: повтор обязан быть записываемым событием, а не ошибкой базы. `V1__initial.sql` не правился — Flyway отвергает изменение контрольной суммы уже применённой миграции (`FlywayValidateException`), это проверено падением контекста тестов.

Стражи: `ReconcileTest.lastArrivedResultWinsEvenWithLowerSeqn` (отказ с меньшим `accepted_seqn`, пришедший позже, снимает подтверждение), `ReconcileTest.duplicateResultIsRecordedAsLate`, `ReconcileTest.repeatedDeliveryOfSameResultIsIgnored` (одна запись, исход `IGNORED`).

**#10 — закрыто полностью.** Очередь разбирательства реализована как производный запрос, без отдельной таблицы: `OperatorController.divergences` (`GET /api/operator/divergences`, только роль `OPERATOR`) перебирает задания и отдаёт те, где `executedByEmulator` больше числа применённых результатов. Состояние задания не меняется — очередь отражает текущую историю, а не отдельный статус, поэтому расхождение не может «застрять» в таблице при ручном исправлении данных.

При отладке найден и исправлен дефект: `JobEventRepository.findByKindOrderByTimeCreatedAsc` принимал `JobEvent.Kind`, тогда как колонка `kind` хранится строкой — запрос из очереди падал с 500 (`Cannot deserialize value of type ... Kind`). Параметр теперь `String`, вызов передаёт `JobEvent.Kind.RECONCILED.name()`. Страж — `ExchangeApiTest.divergenceQueueAnswersWithoutServerError` (идёт по HTTP, а не в репозиторий).

**#8 — правка содержания приведена к общему контракту.** `OperatorController.EditRequest` принимал `payload` строкой, а витрина инициатора — JSON-объектом, поэтому клиент, единообразно отправляющий `payload` объектом, получал 400 (`Cannot deserialize value of type java.lang.String from Object value`). Тип поля сменён на `Map<String, Object>`, сериализация выполняется тем же `InitiatorController.toJson`, что и при создании задания. Живой прогон: `POST /api/operator/jobs/{id}/content` → 200, `internalState: ACCEPTED`, `businessKey` неизменен, в истории `CONTENT_EDITED`. Страж — `ExchangeApiTest.contentEditAcceptsJsonPayloadAndKeepsBusinessKey` и `ExchangeApiTest.contentEditIsOperatorOnly`.

## 6. Покрытие тестами

Таблица отражает состояние аудита **до** правки кода: ни одно расхождение тестами не ловилось.
Столбец «Страж» — тест, добавленный вместе с исправлением.

| # | Существующий тест на момент аудита | Страж после исправления |
| --- | --- | --- |
| #1 | `ExchangeApiTest.reportContainsOnlyConfirmedExecution` — проверяет пустой отчёт, эмулятор не задействован | `ReconcileTest.executedWithoutResponseIsDivergence` — журнал недоступен → `executedByEmulator = -1`, `divergence = false` (`-1` значит «не прочитано», а не «ноль исполнений») |
| #2 | `JobTransitionsTest.operatorDeclarationIsNotExecution` — проверял `internal_state`, не витрину | тот же тест дополнен проверкой `InitiatorView.AWAITING_RESULT` и `resultConfirmed = false` |
| #3 | нет теста порядка результатов | `ReconcileTest.lastArrivedResultWinsEvenWithLowerSeqn`, `ReconcileTest.duplicateResultIsRecordedAsLate`, `ReconcileTest.repeatedDeliveryOfSameResultIsIgnored` |
| #4 | `JobTransitionsTest.newJobIsSendingForInitiator` фиксировал старое поведение | переименован в `acceptedIsDoneForInitiatorOnceReceived`: `ACCEPTED` → `DONE`, `resultConfirmed = false` |
| #5 | нет теста доотправки после падения | `ReconcileTest.resendReusesDeliveryIdOfUnfinishedAttempt` |
| #7 | `ReportController` не покрыт | `ExchangeApiTest.reportRowCarriesConfirmationFields` (поля строки отчёта), `ExchangeApiTest.reportDoesNotConfirmWithoutResult` (без результата отчёта нет) |
| #9 | нет теста автоповтора `PERMANENT_ERROR` | `DeliveryWorkerTest.temporaryErrorIsResent`, `DeliveryWorkerTest.malformedInPermanentErrorIsNotResent` |
| #10 | нет теста | `ReconcileTest.executedWithoutResponseIsDivergence` (проверяет событие), `ExchangeApiTest.divergenceQueueAnswersWithoutServerError` (HTTP-страж очереди), `ExchangeApiTest.divergenceQueueIsOperatorOnly` |
| #8 | правка содержания не покрыта HTTP-тестом | `ExchangeApiTest.contentEditAcceptsJsonPayloadAndKeepsBusinessKey`, `ExchangeApiTest.contentEditIsOperatorOnly` |

## 7. Что не проверено

- Тест независимости из ADR 0003 воспроизведён: `scripts/independence-check.py` (18 проверок) и
  `scripts/independence-check.py --negative-control` (12 проверок) проходят на стенде. Скрипт
  останавливает сервис `app` через `docker compose stop app`, отправляет исполнение прямо в
  эмулятор по тому же `business_key` (ожидается `duplicate=true`), поднимает `app` и сверяет
  `executedCount`, `resultsReceived` и `divergence`. Ограничение: нужен docker CLI и доступ к
  `docker compose` того проекта, что поднят на проверяемых портах.
- Поведение при перезапуске `app` с незавершёнными `SENDING`-попытками: сам перезапуск процесса на стенде не воспроизводился, но его последствия проверены тестом — `ReconcileTest.unfinishedAttemptKeepsDeliveryIdAndAcceptsLateResult` (попытка остаётся в `SENDING` с тем же `deliveryId`, результат применяется к заданию).
- Очередь разбирательства расхождений для оператора: проверено живым запросом (`GET /api/operator/divergences` → 200, `{"count":0,"divergences":[]}`); наполнение очереди при реальном расхождении покрыто тестом `ReconcileTest.executedWithoutResponseIsDivergence`, но вручную на стенде расхождение не воспроизводилось.
- `./scripts/check.sh` в оболочке без активации `mise` проверен: `tool_bin()` ищет бинарь в `PATH`, затем в `.tools/`, затем в дереве `mise installs`, а `node` выбирается по `mise.toml`. Прежний дефект (`line 14: typos: command not found`) закрыт; повторён в `env -i`-оболочке — итог `OK`.
- `diff-cover` в агрегатном прогоне не сверяет порог: базы `origin/main` в репозитории нет, шаг пишет «No lines with coverage information». Покрытие подтверждается мутационным прогоном StrykerJS (73 % общий, 80 % по покрытому коду).

## 8. Итоговая проверка

Прогоны выполнены на реальном PostgreSQL (`localhost:15433`), Testcontainers не используется — см. раздел 7.

| Проверка | Команда | Результат |
| --- | --- | --- |
| Тесты `app` | `cd app && ./gradlew spotlessCheck test` | `BUILD SUCCESSFUL`, 43 теста, 0 падений (`ExchangeApiTest` 18, `ReconcileTest` 11, `JobTransitionsTest` 10, `DeliveryWorkerTest` 4) |
| Форматирование `app` | `cd app && ./gradlew spotlessCheck` | без нарушений |
| Тесты `emulator` | `cd emulator && ./gradlew test` | в модуле нет ни одного теста — `build/test-results/` пуст; эмулятор проверяется живыми запросами (см. ниже) |
| Форматирование `emulator` | `cd emulator && ./gradlew spotlessCheck` | без нарушений |
| Скрипты качества | `./scripts/check.sh` (в `env -i` оболочке без активации mise) | ruff, ruff format, `ty`, rumdl, `typos`, `shellcheck`, `gitleaks` (no leaks), `lychee` (17 OK / 4 excluded), hadolint и squawk — пропуск (нет `Dockerfile` и `*.sql`), `node v24.18.0` из дерева mise, dependency-cruiser (12 модулей, 0 нарушений), Stryker (156 мутантов, 73 %), Playwright 16/16, сборка архива — итог `OK` |

Перепроверить после правок: `cd app && ./gradlew spotlessCheck test`, `cd emulator && ./gradlew spotlessCheck test`, `./scripts/check.sh`.

### Повтор на чистой машине (Debian 13, fresh DB, порты 18090/18091/15435)

Прогон на второй машине с пустой базой: `e2e.py`, `independence-check.py` и Playwright
идут с другими портами. Именно здесь проявился дефект со схемой.

| Проверка | Команда (на Debian) | Результат |
| --- | --- | --- |
| Тесты `app` | `eclipse-temurin:23-jdk` + `TEST_DB_URL=jdbc:postgresql://host.docker.internal:15433/exchange_test`, `./gradlew spotlessCheck test` | `BUILD SUCCESSFUL`, **43 теста, 0 падений** |
| Тесты `emulator` | тот же образ, `./gradlew spotlessCheck test` | `BUILD SUCCESSFUL` |
| Фронт | `npm ci`, `npm run typecheck`, `npm run lint` | без замечаний |
| Сквозной | `python3 scripts/e2e.py --url …:18090 --emulator …:18091` | все проверки пройдены |
| Независимость | `COMPOSE_PROJECT_NAME=mt-run python3 scripts/independence-check.py …` и `--negative-control` | «Независимость эмулятора подтверждена» в обоих режимах |
| Playwright | `E2E_BASE_URL=http://localhost:18090 E2E_EMULATOR_URL=http://localhost:18091 npx playwright test` | **16 passed** |
| Python | `uv tool run ruff check .` и `ruff format --check .` | All checks passed, 20 файлов |

Найдено этим прогоном и исправлено (коммиты `f561e37`, `6a83f48`):

1. **Пустая `app_user` в чистой базе.** Демо-пользователи нигде не засеивались, `X-User: ops`
   давал 401, 15 проверок `e2e.py` падали. Тесты маскировали дефект — создавали
   пользователей сами. Засев `ivan`/`ops` перенесён в `V1__initial.sql`, тест берёт их из миграции.
2. **`independence-check.py` не находил compose-проект** при ином имени: проверка
   «app действительно недоступен» падала. Теперь `COMPOSE_PROJECT_NAME` или имя каталога, `-p` явно.
3. **Playwright хардкодил `localhost:8081`** для эмулятора; на машине с занятым 8081
   пять тестов падали 404. Адрес настраивается через `E2E_EMULATOR_URL`.

Следствие: правка `V1__initial.sql` меняет контрольную сумму Flyway. База, поднятая
до правки, требует `docker compose down -v` — иначе `app` не стартует (`Migration checksum mismatch`).

### Живой прогон через compose (app 8080, emulator 8081, postgres 15433)

| Сценарий | Наблюдаемый результат |
| --- | --- |
| Нормальный обмен (`POST /api/initiator/jobs`, `X-User: ivan`) | `SENDING` → через ~3 с `DONE`, `resultConfirmed: true`, `internalState: EXECUTED`; `/reconcile` → `divergence: false`, `executedByEmulator: 1` |
| `LOSE_RESPONSE_AFTER_EXECUTION` + 2 повтора | журнал эмулятора `count 1`, `executedCount 1` — двойного исполнения нет; в приложении 3 попытки `ACCEPTED`; `/reconcile` → `attemptsSent: 3`, `resultsReceived: 1`, `divergence: false` (разные `delivery_id`, дедуп по `business_key` у эмулятора) |
| Аутентификация: запрос без `X-User` или с неизвестным пользователем (`GET /api/initiator/jobs`) | 401 `{"error":"не указан пользователь (X-User)"}` |
| Чужая роль: `ivan` → `/api/operator/divergences`, `ops` → `/api/initiator/jobs` | 403 |
| `UNAVAILABLE` затем `NORMAL` + повтор | `{"outcome":"TEMPORARY"}` → `{"outcome":"ACCEPTED"}`, задание не откатывается из `EXECUTED` |
| `POST /jobs/{id}/declare` по уже подтверждённому исполнению | `409 {"error":"исполнение уже подтверждено"}`; витрина остаётся `DONE`, отчёт относит задание к `executed`, не к `declaredNotConfirmed` |
| Внешний `businessKey` при создании + `LOSE_RESPONSE_AFTER_EXECUTION` | ключ `56b36b3b-…` из запроса попал в задание (`GET /api/operator/jobs/{id}` → тот же `businessKey`, `internalState: EXECUTED`), в сценарий эмулятора (`GET /scenarios/{key}` → `mode: LOSE_RESPONSE_AFTER_EXECUTION`) и в его журнал (`count 1`, `executedCount 1`); результат подтянут воркером (`RESULT_APPLIED`); `/reconcile` → `attemptsSent: 2`, `resultsReceived: 1`, `divergence: false`; `/retry` → `ACCEPTED`, журнал по-прежнему `count 1` |
| `businessKey` не UUID | `400 {"error":"businessKey не UUID"}`, задание не создаётся |

Записи предыдущих попыток сохраняют пустые `responseCode`/`errorKind` в ответе `GET /api/operator/jobs/{id}` при `state=ACCEPTED` — ожидаемо для успешной отправки.
