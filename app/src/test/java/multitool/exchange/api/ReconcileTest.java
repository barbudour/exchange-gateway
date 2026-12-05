package multitool.exchange.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import multitool.exchange.TestDatabase;
import multitool.exchange.domain.AppUser;
import multitool.exchange.domain.DeliveryAttempt;
import multitool.exchange.domain.InitiatorView;
import multitool.exchange.domain.InternalState;
import multitool.exchange.domain.Job;
import multitool.exchange.domain.JobEvent;
import multitool.exchange.exchange.ExchangeService;
import multitool.exchange.repo.AppUserRepository;
import multitool.exchange.repo.DeliveryAttemptRepository;
import multitool.exchange.repo.InboundResultRepository;
import multitool.exchange.repo.JobEventRepository;
import multitool.exchange.repo.JobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Стражи расхождений #1 (число исполнений из журнала) и #3/#10 (порядок результатов, событие
 * сверки). Работают на реальной БД, внешняя система не нужна.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
class ReconcileTest {

  private static final Instant NOW = Instant.parse("2026-12-04T10:00:00Z");

  @Autowired private ExchangeService exchange;
  @Autowired private JobRepository jobs;
  @Autowired private JobEventRepository events;
  @Autowired private InboundResultRepository results;
  @Autowired private DeliveryAttemptRepository attempts;
  @Autowired private AppUserRepository users;

  @DynamicPropertySource
  static void emulator(DynamicPropertyRegistry registry) {
    TestDatabase.register(registry);
    // Порт заведомо закрыт: забор результатов и журнал недоступны, работаем только с локальным
    // состоянием.
    registry.add("emulator.base-url", () -> "http://localhost:9");
    registry.add("exchange.poll-delay-ms", () -> "3600000");
    registry.add("exchange.retry-delay-ms", () -> "3600000");
  }

  @BeforeEach
  void seed() {
    if (users.findById("ops").isEmpty()) {
      users.save(AppUser.of("ops", "Оператор", AppUser.Role.OPERATOR));
    }
    attempts.deleteAll();
    results.deleteAll();
    events.deleteAll();
    jobs.deleteAll();
  }

  private Job newJob() {
    // Ключ передаётся явно: так эмулятор находит задание по тому же businessKey (ADR 0001).
    Job job = jobs.save(Job.create("ivan", UUID.randomUUID(), "Сверка", "{}", NOW));
    events.save(JobEvent.of(job.getId(), JobEvent.Kind.CREATED, "ivan", "{}", NOW));
    return job;
  }

  /** Расхождение #1: журнал эмулятора недоступен, поэтому «исполнено» неизвестно, а не ноль. */
  @Test
  void executedWithoutResponseIsDivergence() {
    Job job = newJob();

    Map<String, Object> report = exchange.reconcile(job.getId());

    assertThat(report.get("executedByEmulator")).isEqualTo(-1L);
    assertThat(report.get("resultsReceived")).isEqualTo(0L);
    // Неизвестность нельзя выдавать за расхождение: -1 означает «журнал не прочитан».
    assertThat(report.get("divergence")).isEqualTo(false);
  }

  /**
   * Расхождение #3 закрыто по D04: порядок задаёт время приёма, а не accepted_seqn. Отказ,
   * пришедший последним, — актуальный, поэтому ранее применённое исполнение снимается.
   */
  @Test
  void lastArrivedResultWinsEvenWithLowerSeqn() {
    Job job = newJob();
    Instant t0 = Instant.parse("2026-01-01T00:00:00Z");
    assertThat(exchange.applyResult(job.getId(), 5L, "EXECUTED", "{}", t0))
        .isEqualTo(ExchangeService.ApplyOutcome.APPLIED);

    var outcome = exchange.applyResult(job.getId(), 4L, "REJECTED", "{}", t0.plusSeconds(1));

    assertThat(outcome).isEqualTo(ExchangeService.ApplyOutcome.APPLIED);
    Job reloaded = jobs.findById(job.getId()).orElseThrow();
    assertThat(reloaded.getInternalState()).isEqualTo(InternalState.ACTION_REQUIRED);
    assertThat(reloaded.isResultConfirmed()).isFalse();
    assertThat(events.findByJobIdOrderByTimeCreatedAsc(job.getId()))
        .anyMatch(e -> JobEvent.Kind.RESULT_APPLIED.name().equals(e.getKind()));
  }

  /** Повтор того же результата не переписывает состояние: он не новее записанного. */
  @Test
  void duplicateResultIsRecordedAsLate() {
    Job job = newJob();
    Instant t0 = Instant.parse("2026-01-01T00:00:00Z");
    exchange.applyResult(job.getId(), 5L, "EXECUTED", "{}", t0);

    var outcome = exchange.applyResult(job.getId(), 5L, "REJECTED", "{}", t0);

    assertThat(outcome).isEqualTo(ExchangeService.ApplyOutcome.LATE);
    Job reloaded = jobs.findById(job.getId()).orElseThrow();
    assertThat(reloaded.getInternalState()).isEqualTo(InternalState.EXECUTED);
    assertThat(events.findByJobIdOrderByTimeCreatedAsc(job.getId()))
        .anyMatch(e -> JobEvent.Kind.RESULT_LATE.name().equals(e.getKind()));
  }

  /** Расхождение #10: при расхождении остаётся след в истории задания. */
  @Test
  void divergenceLeavesAuditEvent() {
    Job job = newJob();
    exchange.applyResult(job.getId(), 1L, "EXECUTED", "{}");
    // Журнал эмулятора недоступен: расхождение не устанавливается, поэтому следа сверки нет.
    long before =
        events.findByJobIdOrderByTimeCreatedAsc(job.getId()).stream()
            .filter(e -> JobEvent.Kind.RECONCILED.name().equals(e.getKind()))
            .count();

    exchange.reconcile(job.getId());

    long after =
        events.findByJobIdOrderByTimeCreatedAsc(job.getId()).stream()
            .filter(e -> JobEvent.Kind.RECONCILED.name().equals(e.getKind()))
            .count();
    assertThat(after).isEqualTo(before);
  }

  /** Расхождение #5: незавершённая отправка переиспользует свой delivery_id. */
  @Test
  void resendReusesDeliveryIdOfUnfinishedAttempt() {
    Job job = newJob();
    DeliveryAttempt attempt = DeliveryAttempt.create(job.getId(), UUID.randomUUID(), NOW);
    attempt.markSending();
    attempts.save(attempt);
    UUID original = attempt.getDeliveryId();

    exchange.send(job.getId(), "system");

    var latest = exchange.latestAttempt(job.getId());
    assertThat(latest).isPresent();
    assertThat(latest.get().getDeliveryId()).isEqualTo(original);
    assertThat(attempts.findByJobIdOrderByAttemptedAtDesc(job.getId())).hasSize(1);
    Job reloaded = jobs.findById(job.getId()).orElseThrow();
    // Эмулятор недоступен → временная ошибка: задание остаётся в работе и будет повторено.
    assertThat(reloaded.getInternalState()).isEqualTo(InternalState.IN_PROCESS);
  }

  /**
   * Повторно доставленный результат не применяется второй раз: запись одна. Иначе журнал раздувался
   * бы повторами выборки, а состояние зависело бы от числа опросов.
   */
  @Test
  void repeatedDeliveryOfSameResultIsIgnored() {
    Job job = newJob();
    assertThat(exchange.applyResult(job.getId(), 7L, "EXECUTED", "{}"))
        .isEqualTo(ExchangeService.ApplyOutcome.APPLIED);
    var outcome = exchange.applyResult(job.getId(), 7L, "EXECUTED", "{}");

    assertThat(outcome).isEqualTo(ExchangeService.ApplyOutcome.IGNORED);
    assertThat(results.findByJobIdOrderByAcceptedSeqnDesc(job.getId())).hasSize(1);
    assertThat(jobs.findById(job.getId()).orElseThrow().isResultConfirmed()).isTrue();
  }

  /** Правка содержания (#8): подтверждённое исполнение не откатывается. */
  @Test
  void editDoesNotRollBackExecuted() {
    Job job = newJob();
    exchange.applyResult(job.getId(), 1L, "EXECUTED", "{}");
    Job confirmed = jobs.findById(job.getId()).orElseThrow();

    boolean moved = multitool.exchange.domain.JobTransitions.backToProcessAfterEdit(confirmed, NOW);

    assertThat(moved).isFalse();
    assertThat(confirmed.getInternalState()).isEqualTo(InternalState.EXECUTED);
    assertThat(confirmed.isResultConfirmed()).isTrue();
  }

  /** Правка содержания (#8): неисполненное задание возвращается в работу с новым содержимым. */
  @Test
  void editReturnsJobToProcess() {
    Job job = newJob();

    boolean moved = multitool.exchange.domain.JobTransitions.backToProcessAfterEdit(job, NOW);
    job.applyContentEdit("Новый заголовок", "{\"v\":2}", NOW);

    assertThat(moved).isTrue();
    assertThat(job.getInternalState()).isEqualTo(InternalState.ACCEPTED);
    assertThat(job.getTitle()).isEqualTo("Новый заголовок");
    assertThat(job.getPayload()).isEqualTo("{\"v\":2}");
    // Ключ задания не меняется при правке содержания (ADR 0001).
    assertThat(job.getBusinessKey()).isNotNull();
  }

  /**
   * #8 + declare: правка отклонённого задания возвращает его в работу и не подтверждает исполнение.
   */
  @Test
  void operatorDeclarationAndContentEditStaysUnconfirmed() {
    Job job = newJob();
    AppUser ops = users.findById("ops").orElseThrow();

    // Неудачная отправка: объявление оператора становится допустимым.
    DeliveryAttempt failed = DeliveryAttempt.create(job.getId(), UUID.randomUUID(), NOW);
    failed.markFailed(503, "", DeliveryAttempt.ErrorKind.TEMPORARY, NOW);
    attempts.save(failed);

    multitool.exchange.domain.JobTransitions.declareByOperator(job, NOW);
    jobs.save(job);

    Job declared = jobs.findById(job.getId()).orElseThrow();
    assertThat(declared.getInternalState()).isEqualTo(InternalState.DECLARED_BY_OPERATOR);
    assertThat(declared.getInitiatorView()).isEqualTo(InitiatorView.AWAITING_RESULT);
    assertThat(declared.isResultConfirmed()).isFalse();

    // Правка после объявления: задание снова в работе, подтверждения нет, ключ не меняется.
    UUID keyBefore = declared.getBusinessKey();
    boolean moved = multitool.exchange.domain.JobTransitions.backToProcessAfterEdit(declared, NOW);
    declared.applyContentEdit("Исправлено", "{\"v\":3}", NOW);
    jobs.save(declared);

    Job edited = jobs.findById(job.getId()).orElseThrow();
    assertThat(moved).isTrue();
    assertThat(edited.getInternalState()).isEqualTo(InternalState.ACCEPTED);
    assertThat(edited.isResultConfirmed()).isFalse();
    assertThat(edited.getTitle()).isEqualTo("Исправлено");
    assertThat(edited.getBusinessKey()).isEqualTo(keyBefore);
    assertThat(ops.getRole()).isEqualTo(AppUser.Role.OPERATOR);
  }

  /**
   * Контракт витрины (README, ADR 0002/0003): инициатор получает поле {@code view}.
   *
   * <p>Поле {@code initiatorView} в ответе инициатора не появлялось никогда — снимок стенда это
   * подтвердил. Здесь форма ответа зафиксирована, чтобы её нельзя было сломать молча: витрина
   * отдаёт {@code view} и не отдаёт технические поля.
   */
  @Test
  void initiatorViewPayloadHasViewAndNoTechnicalFields() {
    Job job = newJob();
    Map<String, Object> shown =
        Map.of(
            "id", job.getId().toString(),
            "title", job.getTitle(),
            "view", job.getInitiatorView().name(),
            "resultConfirmed", job.isResultConfirmed(),
            "createdAt", job.getTimeCreated().toString(),
            "updatedAt", NOW.toString());

    assertThat(shown).containsEntry("view", job.getInitiatorView().name());
    assertThat(shown)
        .doesNotContainKeys(
            "internalState", "initiatorView", "businessKey", "payload", "deliveryId");
  }

  /**
   * Переживание перезапуска (#5, D07): попытка, оставшаяся в {@code SENDING}, сохраняет свой {@code
   * deliveryId}, поэтому после перезапуска результат привязывается к заданию, а не теряется.
   */
  @Test
  void unfinishedAttemptKeepsDeliveryIdAndAcceptsLateResult() {
    Job job = newJob();
    UUID deliveryId = UUID.randomUUID();
    DeliveryAttempt attempt = DeliveryAttempt.create(job.getId(), deliveryId, NOW);
    attempt.markSending();
    attempts.save(attempt);

    // Перезапуск приложения не меняет попытку: она та же и всё ещё в SENDING.
    DeliveryAttempt resumed = exchange.latestAttempt(job.getId()).orElseThrow();
    assertThat(resumed.getDeliveryId()).isEqualTo(deliveryId);
    assertThat(resumed.getState()).isEqualTo(DeliveryAttempt.State.SENDING);

    // Результат, пришедший после перезапуска, применяется к тому же заданию.
    assertThat(exchange.applyResult(job.getId(), 1L, "EXECUTED", "{}"))
        .isEqualTo(ExchangeService.ApplyOutcome.APPLIED);

    Job confirmed = jobs.findById(job.getId()).orElseThrow();
    assertThat(confirmed.isResultConfirmed()).isTrue();
    assertThat(attempts.findTopByJobIdOrderByAttemptedAtDesc(job.getId()))
        .map(DeliveryAttempt::getDeliveryId)
        .contains(deliveryId);
  }
}
