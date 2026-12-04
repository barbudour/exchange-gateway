# Соответствие кода ADR 0001–0003 и вводным D01–D08

Аудит read-only: код, миграции, ADR и тесты не изменялись. Каждая строка проверяется `grep` по указанной строке файла.

Статусы:

- **соответствует** — реализация подтверждена чтением кода по указанной строке.
- **расхождение** — реализация есть, но отклоняется от ADR/вводной (номер — в разделе «Расхождения»).
- **не реализовано** — требуемого поведения нет в коде.
- **не проверено** — утверждение нельзя подтвердить этим аудитом (нужен прогон).

## 1. ADR 0001 — два идентификатора

| Требование ADR | Ссылка в ADR | Где в коде | Статус |
| --- | --- | --- | --- |
| `business_key` создаётся один раз и не меняется | `docs/adr/0001-two-identifiers.md:15` | `app/src/main/resources/db/migration/V1__initial.sql:4` (`business_key uuid NOT NULL UNIQUE`), `app/src/main/java/multitool/exchange/domain/Job.java:110` (`applyContentEdit` не трогает ключ) | соответствует |
| `delivery_id` новый на каждую отправку | `docs/adr/0001-two-identifiers.md:16` | `app/src/main/java/multitool/exchange/exchange/ExchangeService.java:82` (`UUID.randomUUID()` на попытку), `V1__initial.sql:29` (`delivery_id uuid NOT NULL UNIQUE`) | соответствует |
| Тот же `delivery_id` при доотправке после падения процесса | `docs/adr/0001-two-identifiers.md:18` | в `send` (`ExchangeService.java:78-89`) всегда создаётся новая попытка; восстановления незавершённой отправки нет | **расхождение #5** |
| Дедупликация исполнения по `business_key` во внешней системе | `docs/adr/0001-two-identifiers.md:24` | `emulator/src/main/java/multitool/emulator/api/ExecutionController.java:71-78` (`findByBusinessKey`, ответ `duplicate=true`) | соответствует |
| Схема: задания + попытки, раздвоение в модели | `docs/adr/0001-two-identifiers.md:24` | `V1__initial.sql:3-22` (`job`), `:24-38` (`delivery_attempt` с FK) | соответствует |
| `business_key` в контракте внешней системы | `docs/adr/0001-two-identifiers.md:25` | `ExchangeService.java:86-89` (`submit(businessKey, deliveryId, …)`) | соответствует |
| Правка содержания сохраняет `business_key` | `docs/adr/0001-two-identifiers.md:20` | `Job.java:110-116`; тест `app/src/test/java/multitool/exchange/domain/JobTransitionsTest.java:94` | соответствует |

## 2. ADR 0002 — две оси статуса

| Требование ADR | Ссылка в ADR | Где в коде | Статус |
| --- | --- | --- | --- |
| Шесть значений `internal_state` | `docs/adr/0002-two-status-axes.md:16` | `app/src/main/java/multitool/exchange/domain/InternalState.java:5-10` | соответствует |
| Подтверждённое исполнение → `EXECUTED` | `docs/adr/0002-two-status-axes.md:16` | `JobTransitions.confirmExecution` (`Job.java:121` + `moveTo`), вызывается из `ExchangeService.java:170` | соответствует |
| Заявление оператора → `DECLARED_BY_OPERATOR`, не `EXECUTED` | `docs/adr/0002-two-status-axes.md:16` | `OperatorController.declare` (`app/src/main/java/multitool/exchange/api/OperatorController.java:203`), `JobTransitions.declareByOperator` | соответствует |
| Отказ по содержанию → `ACTION_REQUIRED` | `docs/adr/0002-two-status-axes.md:16` | `JobTransitions.markContentRejected`, вызовы `ExchangeService.java:105`, `:168` | соответствует |
| Долгий сбой без автоповтора не превращается в терминал (автоповтор без лимита) | `docs/adr/0002-two-status-axes.md:16` | `ExchangeService.java:109-119` (`>=500` или `0` → `TEMPORARY`); `app/src/main/java/multitool/exchange/outbox/DeliveryWorker.java:26-48` | **расхождение #9** (автоповтор не поднимает `PERMANENT_ERROR`) |
| Витрина: подтверждение получения → «Выполнено» | `docs/adr/0002-two-status-axes.md:18` | `app/src/main/java/multitool/exchange/domain/Views.java:13` — `ACCEPTED, IN_PROCESS -> SENDING` | **расхождение #4** |
| Витрина не выдумывает исполнение: `DECLARED_BY_OPERATOR` не «Выполнено» | `docs/adr/0002-two-status-axes.md:18`, `:28` (D06) | `Views.java:10` — `EXECUTED, DECLARED_BY_OPERATOR -> DONE`; `InitiatorController` показывает `view` без признака подтверждения (`app/src/main/java/multitool/exchange/api/InitiatorController.java:128-136`) | **расхождение #2** |
| Пометка «результат подтверждён» только при `EXECUTED` | `docs/adr/0002-two-status-axes.md:18` | поле `resultConfirmed` в ответе есть (`InitiatorController.java:131`), но оно `false` и при `DONE` от заявления оператора | **расхождение #2** |
| Отчёт и сверка — только по `internal_state` | `docs/adr/0002-two-status-axes.md:20` | `app/src/main/java/multitool/exchange/api/ReportController.java:39` (фильтр `InternalState.EXECUTED`), `:51` (`DECLARED_BY_OPERATOR` в отдельной колонке), `ExchangeService.java:209-223` | соответствует |
| Реальный результат после `DECLARED_BY_OPERATOR` → `EXECUTED`, заявление остаётся в истории | `docs/adr/0002-two-status-axes.md:22` | `ExchangeService.java:169` (`confirmExecution` поверх `DECLARED_BY_OPERATOR`), таблица `operator_declaration` не удаляется (`V1__initial.sql:72-82`); тест `JobTransitionsTest.java:48` | соответствует |
| В отчёте по выполненным — кто и когда подтвердил, `business_key`, результат, `accepted_seqn` | `docs/adr/0002-two-status-axes.md:26` | `ReportController.java:44-47`: `confirmedBy` захардкожен `"system"`, `accepted_seqn` и результат не выводятся | **расхождение #7** |

## 3. ADR 0003 — эмулятор как источник правды

| Требование ADR | Ссылка в ADR | Где в коде | Статус |
| --- | --- | --- | --- |
| Отдельный процесс и отдельная схема PostgreSQL | `docs/adr/0003-emulator-source-of-truth.md:11`, `:23` | `compose.yaml` (сервисы `postgres`, `app`, `emulator`), отдельный `emulator/src/main/resources/db/migration/V1__initial.sql` | соответствует |
| При приёме задания пишется запись с `business_key`, `delivery_id`, временем | `docs/adr/0003-emulator-source-of-truth.md:13` | `ExecutionController.java:80-83` (`Execution.received(...)` → `executions.save`) | соответствует |
| При исполнении пишется факт и `accepted_seqn` | `docs/adr/0003-emulator-source-of-truth.md:14` | `ExecutionController.java:89-92` (`executed` + `ResultOutbox.of(... "EXECUTED" ...)`) | соответствует |
| Журнал отдаётся через API, основное приложение только читает | `docs/adr/0003-emulator-source-of-truth.md:15` | `ExecutionController.java:123-146` (`GET /executions`), клиент `app/src/main/java/multitool/exchange/exchange/EmulatorClient.java:68` | соответствует |
| Сверка сравнивает три числа по `business_key` | `docs/adr/0003-emulator-source-of-truth.md:17` | `ExchangeService.java:211-222` (`attemptsSent`, `resultsReceived`, `executedByEmulator`, `divergence`) | **расхождение #1** (третье число считается не по фактам исполнения) |
| Расхождение не исправляется автоматически | `docs/adr/0003-emulator-source-of-truth.md:17` | `ExchangeService.java:209-223` — только чтение; событие `RECONCILED` объявлено (`JobEvent.java:26`), но нигде не пишется | соответствует (проверка «очередь оператора» — см. #10) |
| Порядок применения результатов — по `accepted_seqn` | `docs/adr/0003-emulator-source-of-truth.md:19` | `ExchangeService.java:140` (`incoming.getAcceptedSeqn() <= previous…`), уникальный индекс `V1__initial.sql:71` | соответствует ADR 0003, **расхождение #3** относительно D04 |
| Сценарии репродуцируются состоянием эмулятора, а не флагами приложения | `docs/adr/0003-emulator-source-of-truth.md:24` | `ExecutionController.java:61-67`, `:81`, `:94` (`NORMAL/UNAVAILABLE/DELAY/CONTENT_REJECT/LOSE_RESPONSE_AFTER_EXECUTION`) | соответствует |
| Тест независимости: журнал эмулятора при остановленном `app` | `docs/adr/0003-emulator-source-of-truth.md:25` | автоматизированного теста нет; вручную в этом аудите не воспроизводился | не проверено |

## 4. Маппинг вводных D01–D08

| № | Требование (кратко) | Реализация | Статус |
| --- | --- | --- | --- |
| D01 | Понятно, требуется ли действие инициатора; двойное нажатие не создаёт дубль молча | `InitiatorController.java:63-73` (окно 30 c, `confirmDuplicate`), `:128-136` (витрина) | соответствует |
| D02 | «Выполнено» по факту получения; в отчёт — только реальный результат | витрина: `Views.java:13`; отчёт: `ReportController.java:39` | **расхождение #4** (витрина) |
| D03 | Получение ≠ исполнение; ответ может потеряться после исполнения; повтор не исполняет дважды | `ExecutionController.java:71-78` (дедуп по `business_key`), `:94-97` (`LOSE_RESPONSE_AFTER_EXECUTION` → 504 после записи исполнения) | соответствует |
| D04 | Новый идентификатор на каждый повтор; последнее пришедшее — актуальное | `ExchangeService.java:82` (новый `delivery_id`), `:140` (отбрасывание меньших `accepted_seqn`) | **расхождение #3** |
| D05 | Автоповтор временных ошибок без лимита; ручной повтор; понятная история; разбор неразбираемого и отказ по содержанию | `DeliveryWorker.java:26-48`, `OperatorController.java:152-166` (retry), `ExchangeService.java:104-124` (`422`→`ACTION_REQUIRED`, прочее→`PERMANENT_ERROR`), история `InitiatorController.java:112-146` | **расхождение #9** (повтор из `PERMANENT_ERROR` не инициируется) |
| D06 | Одна кнопка «Считать выполненным»; внутреннее состояние честное; действия объяснимы | `OperatorController.java:171-209`, `JobTransitions.declareByOperator`, `V1__initial.sql:72-82` | соответствует по состоянию; витрина — см. #2 |
| D07 | Задание не теряется при недоступности и перезапуске; сопоставление двух систем; роли не смешиваются | `V1__initial.sql:3-22` (персистентность), `OperatorController.java:211-221` (`reconcile`), `Roles`/`requireOperator` и `InitiatorController.java:69-75` | соответствует; поведение при рестарте в этом аудите не воспроизводилось |
| D08 | Отдельный локальный эмулятор с сохраняемым состоянием, четыре сценария, независимая проверка числа исполнений | `ExecutionController.java:61-97`, `:123-146`; `reconcile` `ExchangeService.java:209-223` | **расхождение #1** (независимое число) |

## 5. Расхождения по приоритету

### #1 — `reconcile` сравнивает число записей журнала, а не число исполнений

`ExecutionController.java:135` отдаёт `count = list.size()`, а сама выборка — `findByBusinessKeyOrderByAcceptedSeqnAsc` (`:125`), то есть список записей журнала. Эмулятор дедуплицирует приём по `business_key` (`:71-78`), поэтому запись одна и та же и при повторах. `ExchangeService.java:214` подставляет это значение как `executedByEmulator`, и `divergence` (`:215`) считается против числа полученных результатов.

Последствия, проверяемые по коду:

- при исполнении без ответа (`LOSE_RESPONSE_AFTER_EXECUTION`) эмулятор исполняет, приложение результаты не получает: `executed = 1`, `resultsReceived = 0` → `divergence = true` (корректно);
- при повторной доставке эмулятор отвечает `duplicate=true` и нового исполнения не делает (`:75-77`), записей в журнале остаётся 1 — при этом `count` не отличит «одно исполнение» от «одна запись»;
- если по одному `business_key` в журнале окажется более одной записи (например, при будущем изменении дедупликации), `count` покажет 2 и даст ложное расхождение.

D08 требует «фактическое число исполнений операции». Минимальный фикс: считать в журнале число записей с состоянием `EXECUTED` (поле `state` уже отдаётся в `:143`) и отдавать его отдельным ключом, например `executedCount`, а `ExchangeService` читать этот ключ.

### #2 — инициатор видит «Выполнено» при `DECLARED_BY_OPERATOR`

`Views.java:10` отображает `DECLARED_BY_OPERATOR` в `DONE` без отдельного признака. ADR 0002 (`:18`) требует: «пометка „результат подтверждён“ появляется только при `EXECUTED`», а строка `:28` прямо говорит, что `DECLARED_BY_OPERATOR` никогда не отражается как выполнение. D06 в `input_data/04-system-integration.md:35` требует, чтобы «внутреннее состояние всегда отражало подтверждённое фактическое исполнение».

Сейчас `InitiatorController.java:131` отдаёт `resultConfirmed`, но при `DONE` от заявления оператора он `false` — инициатор видит зелёную отметку без пояснения, что результата нет.

Минимальный фикс: ввести отдельное значение витрины (или булево поле «подтверждено») для `DECLARED_BY_OPERATOR` и не показывать его как выполненное с отметкой результата.

### #3 — порядок результатов расходится с буквальным D04

`input_data/04-system-integration.md:29`: «Последнее пришедшее сообщение всегда должно считаться актуальным, даже если оно создано раньше уже обработанного». ADR 0003 (`:19`) сознательно выбрал обратное: порядок только по `accepted_seqn`, потому что часы не синхронизированы.

Код следует ADR (`ExchangeService.java:140`), то есть формально нарушает D04. Это не ошибка реализации, а незакрытое противоречие документов. Требуется отдельный ADR, фиксирующий трактовку D04 (по `accepted_seqn`), с явной ссылкой на отказ от порядка по времени. Переписывать ADR 0003 под код в рамках этого аудита не следует.

### #4 — витрина не показывает «Выполнено» по факту получения

`Views.java:13`: `ACCEPTED, IN_PROCESS -> SENDING`. ADR 0002 (`:18`) и D02 (`04-system-integration.md:23`) требуют показывать «Выполнено» сразу после подтверждения получения. Сейчас инициатор видит «Отправляется» всё время, пока эмулятор не вернул результат.

Это нужно развести с #2: одно расхождение — «показываем выполнение слишком рано», другое — «не показываем вовсе». Оба указывают на `Views.of` как единственное место правки.

### #5 — нет доотправки с прежним `delivery_id`

ADR 0001 (`:18`): «Доотправка после рестарта переиспользует `delivery_id` упавшей отправки». В `ExchangeService.send` (`:82`) попытка всегда создаётся через `UUID.randomUUID()`. Незавершённые попытки состояния `SENDING` при старте не восстанавливаются — поиска по состоянию в коде нет.

Фикс: при отправке искать существующую попытку в состоянии `SENDING` для задания и переиспользовать её `delivery_id`.

### #7 — в отчёте захардкожено «кто подтвердил»

`ReportController.java:45`: `"confirmedBy", "system"`. ADR 0002 (`:26`) требует «кто и когда подтвердил», а также попадание в отчёт `accepted_seqn` и результата. Ни `accepted_seqn`, ни результат в строку отчёта не выводятся, хотя `inbound_result` их хранит (`V1__initial.sql:59-67`).

### #9 — автоповтор не поднимает задание из `PERMANENT_ERROR`

`DeliveryWorker.java:29-33` выбирает только `ACCEPTED` и `IN_PROCESS`. Задание, получившее `PERMANENT_ERROR` (`ExchangeService.java:121-124`, ответ не 422 и не ≥500), в выборку не попадает никогда. D05 требует автоповтор временных ошибок без лимита — сам этот случай покрыт автоповтором, но «понятная история» и ручной повтор есть только у оператора. Формально D05 не нарушен, однако в `docs/quality-gates/GAPS.md` это уже отмечалось: задачи в `PERMANENT_ERROR` остаются без автоматического повтора даже если причина временная и не распознана как `>=500`.

### #10 — событие `RECONCILED` объявлено, но не пишется

`JobEvent.java:26` содержит `RECONCILED`, однако вызовов записи нет ни в `OperatorController.java:211-221`, ни в `ExchangeService.java:209-223`. Сверка не оставляет следа в истории — только возвращает JSON. ADR 0003 требует «расхождение не исправляется автоматически — оно попадает в очередь разбирательства оператора»; очередь расхождений как таблица/эндпоинт не реализована.

## 6. Покрытие тестами

| Расхождение | Существующий тест | Должен был бы упасть |
| --- | --- | --- |
| #1 | `ExchangeApiTest.reportContainsOnlyConfirmedExecution` (`app/src/test/java/multitool/exchange/api/ExchangeApiTest.java:126`) — проверяет пустой отчёт, эмулятор не задействован | нет |
| #2 | `JobTransitionsTest.operatorDeclarationIsNotExecution` (`:39`) — проверяет `internal_state`, но не `initiator_view` | частично: тест проверяет состояние, не витрину → не падает |
| #2 | `JobTransitionsTest.confirmationMakesDoneAndMarksResultConfirmed` (`:29`) | нет |
| #3 | нет теста порядка результатов | нет |
| #4 | `JobTransitionsTest.newJobIsSendingForInitiator` (`:21`) фиксирует текущее поведение | нет; тест закрепляет расхождение |
| #5 | нет теста доотправки после падения | нет |
| #7 | `ReportController` тестом не покрыт (ни одного теста отчёта с непустым списком) | нет |
| #9 | нет теста автоповтора `PERMANENT_ERROR` | нет |
| #10 | нет теста | нет |

Вывод: ни одно расхождение сейчас не ловится тестами. Наиболее дешёвые тесты-стражи: `reconcile` на сценарии «исполнено без ответа» (#1), `Views.of(DECLARED_BY_OPERATOR)` (#2), порядок двух результатов с убывающим `accepted_seqn` (#3), поля отчёта (#7).

## 7. Что не проверено

- Тест независимости из ADR 0003 (остановить `app`, дать эмулятору исполнить, перезапустить) — вручную не воспроизводился.
- Поведение при перезапуске `app` с незавершёнными `SENDING`-попытками.
- `scripts/check.sh` и `spotlessCheck` в этом аудите не запускались: код не менялся, добавлен только этот документ.
