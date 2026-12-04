package multitool.exchange.outbox;

import multitool.exchange.domain.InternalState;
import multitool.exchange.exchange.ExchangeService;
import multitool.exchange.repo.JobRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Автоматический повтор временных ошибок без ограничения числа попыток (D05). */
@Component
public class DeliveryWorker {

  private final JobRepository jobs;
  private final ExchangeService exchange;

  public DeliveryWorker(JobRepository jobs, ExchangeService exchange) {
    this.jobs = jobs;
    this.exchange = exchange;
  }

  @Scheduled(fixedDelayString = "${exchange.poll-delay-ms:1000}")
  public void ingestResults() {
    exchange.ingestResults();
  }

  @Scheduled(fixedDelayString = "${exchange.retry-delay-ms:2000}")
  public void retryTemporary() {
    jobs.findAll().stream()
        .filter(
            j ->
                j.getInternalState() == InternalState.ACCEPTED
                    || j.getInternalState() == InternalState.IN_PROCESS)
        .limit(50)
        .forEach(
            j -> {
              var last = jobs.findById(j.getId()).orElseThrow();
              boolean needsSend = last.getInternalState() == InternalState.ACCEPTED;
              if (!needsSend) {
                var attempt = exchange.latestAttempt(last.getId());
                needsSend =
                    attempt.isPresent()
                        && attempt.get().getErrorKind()
                            == multitool.exchange.domain.DeliveryAttempt.ErrorKind.TEMPORARY;
              }
              if (needsSend) {
                exchange.send(last.getId(), "system");
              }
            });
  }
}
