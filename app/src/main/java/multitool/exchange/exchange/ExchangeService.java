package multitool.exchange.exchange;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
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

  /** Применение результата по accepted_seqn (ADR 0003). Одна запись на результат. */
  @Transactional
  public ApplyOutcome applyResult(UUID jobId, long acceptedSeqn, String status, String body) {
    Job job = jobs.findById(jobId).orElseThrow();
    Optional<InboundResult> previous = results.findTopByJobIdOrderByAcceptedSeqnDesc(jobId);
    Instant now = Instant.now();
    InboundResult incoming = InboundResult.of(jobId, null, acceptedSeqn, status, body, now);

    if (previous.isPresent() && incoming.getAcceptedSeqn() <= previous.get().getAcceptedSeqn()) {
      incoming.markLate();
      results.save(incoming);
      events.save(
          JobEvent.of(
              jobId,
              JobEvent.Kind.RESULT_LATE,
              "system",
              "{\"acceptedSeqn\":" + acceptedSeqn + "}",
              now));
      return ApplyOutcome.LATE;
    }
    if (job.isResultConfirmed()) {
      incoming.markLate();
      results.save(incoming);
      events.save(
          JobEvent.of(
              jobId,
              JobEvent.Kind.RESULT_LATE,
              "system",
              "{\"reason\":\"после подтверждения\"}",
              now));
      return ApplyOutcome.LATE;
    }
    incoming.markApplied();
    results.save(incoming);
    if ("REJECTED".equals(status)) {
      JobTransitions.markContentRejected(job, now);
    } else {
      JobTransitions.confirmExecution(job, now);
    }
    events.save(
        JobEvent.of(
            jobId,
            JobEvent.Kind.RESULT_APPLIED,
            "system",
            "{\"acceptedSeqn\":" + acceptedSeqn + "}",
            now));
    return ApplyOutcome.APPLIED;
  }

  /**
   * Забирает результаты из эмулятора и применяет их по accepted_seqn. Каждый результат идёт
   * отдельной транзакцией: сбой одного не роняет пакет.
   */
  public int ingestResults() {
    int applied = 0;
    for (var item : emulator.pullResults()) {
      try {
        UUID businessKey = UUID.fromString(String.valueOf(item.get("businessKey")));
        long seqn = ((Number) item.get("acceptedSeqn")).longValue();
        String status = String.valueOf(item.get("status"));
        var job = jobs.findByBusinessKey(businessKey);
        if (job.isEmpty()) {
          continue;
        }
        if (transactionTemplate.execute(tx -> applyResult(job.get().getId(), seqn, status, "{}"))
            == ApplyOutcome.APPLIED) {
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
