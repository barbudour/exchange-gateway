package multitool.exchange.exchange;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import multitool.exchange.domain.DeliveryAttempt;
import multitool.exchange.domain.InboundResult;
import multitool.exchange.domain.Job;
import multitool.exchange.domain.JobEvent;
import multitool.exchange.domain.JobTransitions;
import multitool.exchange.repo.DeliveryAttemptRepository;
import multitool.exchange.repo.InboundResultRepository;
import multitool.exchange.repo.JobEventRepository;
import multitool.exchange.repo.JobRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Серверная логика обмена: создание, отправка, повтор, приём результата. */
@Service
public class ExchangeService {

  private final JobRepository jobs;
  private final DeliveryAttemptRepository attempts;
  private final JobEventRepository events;
  private final InboundResultRepository results;
  private final EmulatorClient emulator;
  private final org.springframework.transaction.support.TransactionTemplate transactionTemplate;

  /**
   * Счётчик приёма: монотонное время получения результатов. Отдельное монотонное число нужно,
   * потому что системные часы могут откатиться, а порядок приёма — нет.
   */
  private final AtomicLong incomingSeq = new AtomicLong();

  public ExchangeService(
      JobRepository jobs,
      DeliveryAttemptRepository attempts,
      JobEventRepository events,
      InboundResultRepository results,
      EmulatorClient emulator,
      org.springframework.transaction.support.TransactionTemplate transactionTemplate) {
    this.jobs = jobs;
    this.attempts = attempts;
    this.events = events;
    this.results = results;
    this.emulator = emulator;
    this.transactionTemplate = transactionTemplate;
  }

  /** Создаёт задание и фиксирует его до ответа инициатору (D07). */
  @Transactional
  public Job create(String initiatorId, UUID businessKey, String title, String payload) {
    Instant now = Instant.now();
    Job job = jobs.save(Job.create(initiatorId, businessKey, title, payload, now));
    events.save(JobEvent.of(job.getId(), JobEvent.Kind.CREATED, initiatorId, "{}", now));
    return job;
  }

  /** Похожее задание в окне дедупликации (D01). */
  @Transactional(readOnly = true)
  public Optional<Job> findRecentDuplicate(
      String initiatorId, String title, String payload, int seconds) {
    return jobs.findFirstByInitiatorIdAndTitleAndPayloadOrderByTimeCreatedDesc(
            initiatorId, title, payload)
        .filter(j -> j.getTimeCreated().isAfter(Instant.now().minusSeconds(seconds)));
  }

  @Transactional(readOnly = true)
  public java.util.Optional<DeliveryAttempt> latestAttempt(UUID jobId) {
    return attempts.findTopByJobIdOrderByAttemptedAtDesc(jobId);
  }

  public enum SendOutcome {
    ACCEPTED,
    DUPLICATE_ACCEPTED,
    TEMPORARY,
    CONTENT_REJECTED,
    MALFORMED
  }

  /**
   * Отправка. Идемпотентность держит ключ задания, а не попытка: незавершённая отправка ({@code
   * SENDING}, процесс упал между локальной записью и ответом) переиспользует свой {@code
   * deliveryId}, иначе повтор создал бы новую операцию во внешней системе (D03).
   */
  @Transactional
  public SendOutcome send(UUID jobId, String actorId) {
    Job job = jobs.findById(jobId).orElseThrow();
    Instant now = Instant.now();
    DeliveryAttempt attempt =
        attempts
            .findTopByJobIdOrderByAttemptedAtDesc(job.getId())
            .filter(a -> a.getState() == DeliveryAttempt.State.SENDING)
            .orElseGet(
                () -> attempts.save(DeliveryAttempt.create(job.getId(), UUID.randomUUID(), now)));
    events.save(
        JobEvent.of(
            job.getId(),
            JobEvent.Kind.DELIVERY_STARTED,
            actorId,
            "{\"deliveryId\":\"" + attempt.getDeliveryId() + "\"}",
            now));

    attempt.markSending();
    JobTransitions.markInProcess(job, now);
    EmulatorClient.SubmitResult res =
        emulator.submit(
            job.getBusinessKey(), attempt.getDeliveryId(), job.getTitle(), job.getPayload());
    job.touch(now);

    if (res.status() == 200) {
      attempt.markAccepted(res.status(), res.body(), now);
      events.save(JobEvent.of(job.getId(), JobEvent.Kind.DELIVERY_ACCEPTED, actorId, "{}", now));
      return SendOutcome.ACCEPTED;
    }
    if (res.status() == 422) {
      attempt.markFailed(res.status(), res.body(), DeliveryAttempt.ErrorKind.CONTENT_REJECTED, now);
      JobTransitions.markContentRejected(job, now);
      events.save(JobEvent.of(job.getId(), JobEvent.Kind.CONTENT_REJECTED, actorId, "{}", now));
      return SendOutcome.CONTENT_REJECTED;
    }
    if (res.status() >= 500 || res.status() == 0) {
      attempt.markTemporary(DeliveryAttempt.ErrorKind.TEMPORARY, res.body(), now);
      events.save(
          JobEvent.of(
              job.getId(),
              JobEvent.Kind.DELIVERY_TEMPORARY,
              actorId,
              "{\"status\":" + res.status() + "}",
              now));
      return SendOutcome.TEMPORARY;
    }
    attempt.markFailed(res.status(), res.body(), DeliveryAttempt.ErrorKind.MALFORMED, now);
    JobTransitions.markMalformed(job, now);
    events.save(JobEvent.of(job.getId(), JobEvent.Kind.MALFORMED, actorId, "{}", now));
    return SendOutcome.MALFORMED;
  }

  public enum ApplyOutcome {
    APPLIED,
    LATE,
    IGNORED
  }

  /**
   * Применение результата по порядку приёма (D04: «последнее пришедшее — актуальное»). Одна запись
   * на результат; accepted_seqn сохраняется для трассировки, порядок по нему не строится, потому
   * что общий с эмулятором счётчик приёма контрактом не объявлен (ADR 0005).
   */
  @Transactional
  public ApplyOutcome applyResult(UUID jobId, long acceptedSeqn, String status, String body) {
    return applyResult(jobId, acceptedSeqn, status, body, Instant.now());
  }

  @Transactional
  public ApplyOutcome applyResult(
      UUID jobId, long acceptedSeqn, String status, String body, Instant receivedAt) {
    Job job = jobs.findById(jobId).orElseThrow();
    Instant now = Instant.now();
    if (results.findByJobIdAndAcceptedSeqnAndStatus(jobId, acceptedSeqn, status).isPresent()) {
      // Тот же результат уже записан: эмулятор отдаёт его повторно после обрыва приёма.
      return ApplyOutcome.IGNORED;
    }
    Optional<InboundResult> last = results.findTopByJobIdOrderByReceivedAtDescIdDesc(jobId);
    InboundResult incoming = InboundResult.of(jobId, null, acceptedSeqn, status, body, receivedAt);

    if (last.isPresent()
        && (!receivedAt.isAfter(last.get().getReceivedAt())
            || (receivedAt.equals(last.get().getReceivedAt())
                && acceptedSeqn <= last.get().getAcceptedSeqn()))) {
      // Пришло не позже уже записанного: перезаписи нет, но приход остаётся в applied_result.
      incoming.markLate();
      results.save(incoming);
      events.save(
          JobEvent.of(
              jobId,
              JobEvent.Kind.RESULT_LATE,
              "system",
              "{\"acceptedSeqn\":" + acceptedSeqn + ",\"reason\":\"не новее применённого\"}",
              now));
      return ApplyOutcome.LATE;
    }

    incoming.markApplied();
    results.save(incoming);
    if ("REJECTED".equals(status)) {
      // Последнее слово за отказом: если ранее было применено исполнение, оно снимается, иначе
      // подтверждение противоречило бы самому свежему результату (D04).
      JobTransitions.withdrawExecution(job, now);
      JobTransitions.markContentRejected(job, now);
    } else {
      JobTransitions.confirmExecution(job, now);
    }
    events.save(
        JobEvent.of(
            jobId,
            JobEvent.Kind.RESULT_APPLIED,
            "system",
            "{\"acceptedSeqn\":" + acceptedSeqn + ",\"status\":\"" + status + "\"}",
            now));
    return ApplyOutcome.APPLIED;
  }

  /**
   * Забирает результаты из эмулятора и применяет их в порядке выборки: последний пришёл — он и
   * актуален (D04). Каждый результат идёт отдельной транзакцией: сбой одного не роняет пакет.
   */
  public int ingestResults() {
    int applied = 0;
    Instant now = Instant.now();
    for (var item : emulator.pullResults()) {
      try {
        UUID businessKey = UUID.fromString(String.valueOf(item.get("businessKey")));
        long seqn = ((Number) item.get("acceptedSeqn")).longValue();
        String status = String.valueOf(item.get("status"));
        var job = jobs.findByBusinessKey(businessKey);
        if (job.isEmpty()) {
          continue;
        }
        // Порядок выборки задаёт время приёма монотонно: результат с тем же действием времени
        // сравнивается по accepted_seqn, поэтому «последнее в пакете» и есть последнее пришедшее.
        long order = incomingSeq.incrementAndGet();
        Instant receivedAt = now.plusNanos(order);
        if (transactionTemplate.execute(
            tx ->
                applyResult(job.get().getId(), seqn, status, "{}", receivedAt)
                    == ApplyOutcome.APPLIED)) {
          applied++;
        }
      } catch (RuntimeException e) {
        // элемент пропускается: следующий цикл заберёт остальное
      }
    }
    return applied;
  }

  /** Сверка: три числа, источник правды — журнал эмулятора (D08). */
  @Transactional
  public Map<String, Object> reconcile(UUID jobId) {
    Job job = jobs.findById(jobId).orElseThrow();
    long attemptsSent = attempts.findByJobIdOrderByAttemptedAtDesc(jobId).size();
    long resultsReceived = results.findByJobIdOrderByAcceptedSeqnDesc(jobId).size();
    Map<String, Object> journal = emulator.journal(job.getBusinessKey());
    long executed =
        journal == null ? -1 : ((Number) journal.getOrDefault("executedCount", -1)).longValue();
    boolean divergence = executed >= 0 && executed != resultsReceived;
    if (divergence) {
      events.save(
          JobEvent.of(
              jobId,
              JobEvent.Kind.RECONCILED,
              "system",
              "{\"executedByEmulator\":"
                  + executed
                  + ",\"resultsReceived\":"
                  + resultsReceived
                  + "}",
              Instant.now()));
    }
    return Map.of(
        "jobId", jobId.toString(),
        "businessKey", job.getBusinessKey().toString(),
        "attemptsSent", attemptsSent,
        "resultsReceived", resultsReceived,
        "executedByEmulator", executed,
        "divergence", divergence);
  }
}
