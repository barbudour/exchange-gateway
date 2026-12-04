package multitool.exchange.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import multitool.exchange.domain.DeliveryAttempt;
import multitool.exchange.domain.InternalState;
import multitool.exchange.domain.Job;
import multitool.exchange.domain.JobTransitions;
import multitool.exchange.exchange.ExchangeService;
import multitool.exchange.repo.JobRepository;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/**
 * Стражи расхождения #9: автоповтор продолжается без лимита после временной ошибки, а постоянная
 * ошибка сама по себе не перезапускает отправку.
 */
class DeliveryWorkerTest {

  private static final Instant NOW = Instant.parse("2026-12-04T10:00:00Z");

  private final JobRepository jobs = Mockito.mock(JobRepository.class);
  private final ExchangeService exchange = Mockito.mock(ExchangeService.class);
  private final DeliveryWorker worker = new DeliveryWorker(jobs, exchange);

  private DeliveryAttempt attempt(DeliveryAttempt.ErrorKind kind) {
    DeliveryAttempt a = DeliveryAttempt.create(UUID.randomUUID(), UUID.randomUUID(), NOW);
    a.markSending();
    if (kind == DeliveryAttempt.ErrorKind.TEMPORARY) {
      a.markTemporary(kind, "timeout", NOW);
    } else {
      a.markFailed(400, "bad", kind, NOW);
    }
    return a;
  }

  /** TEMPORARY: поток повторяет отправку, счётчик попыток не ограничен. */
  @Test
  void temporaryErrorIsResent() {
    Job job = Job.create("ivan", null, "Повтор", "{}", NOW);
    DeliveryAttempt failed = attempt(DeliveryAttempt.ErrorKind.TEMPORARY);
    when(jobs.findAll()).thenReturn(List.of(job));
    when(jobs.findById(any())).thenReturn(Optional.of(job));
    when(exchange.latestAttempt(any())).thenReturn(Optional.of(failed));

    worker.retryTemporary();

    verify(exchange).send(any(), anyString());
  }

  /** MALFORMED: постоянная ошибка не отправляется повторно сама по себе (D05). */
  @Test
  void malformedErrorIsNotResent() {
    Job job = Job.create("ivan", null, "Постоянная", "{}", NOW);
    DeliveryAttempt failed = attempt(DeliveryAttempt.ErrorKind.MALFORMED);
    when(jobs.findAll()).thenReturn(List.of(job));
    when(jobs.findById(any())).thenReturn(Optional.of(job));
    when(exchange.latestAttempt(any())).thenReturn(Optional.of(failed));

    worker.retryTemporary();

    verify(exchange, never()).send(any(), anyString());
  }

  /**
   * MALFORMED в PERMANENT_ERROR: задание попадает в выборку воркера, но не отправляется, пока
   * последняя попытка не станет TEMPORARY (ADR 0002, D05).
   */
  @Test
  void malformedInPermanentErrorIsNotResent() {
    Job job = Job.create("ivan", null, "Возврат", "{}", NOW);
    JobTransitions.markMalformed(job, NOW);
    DeliveryAttempt failed = attempt(DeliveryAttempt.ErrorKind.MALFORMED);
    when(jobs.findAll()).thenReturn(List.of(job));
    when(jobs.findById(any())).thenReturn(Optional.of(job));
    when(exchange.latestAttempt(any())).thenReturn(Optional.of(failed));

    worker.retryTemporary();

    assertThat(job.getInternalState()).isEqualTo(InternalState.PERMANENT_ERROR);
    verify(exchange, never()).send(any(), anyString());
  }

  /** EXECUTED: подтверждённое исполнение не трогается. */
  @Test
  void executedJobIsNotResent() {
    Job job = Job.create("ivan", null, "Готово", "{}", NOW);
    JobTransitions.confirmExecution(job, NOW);
    when(jobs.findAll()).thenReturn(List.of(job));

    worker.retryTemporary();

    verify(exchange, never()).send(any(), anyString());
  }
}
