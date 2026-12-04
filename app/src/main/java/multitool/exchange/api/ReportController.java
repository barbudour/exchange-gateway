package multitool.exchange.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import multitool.exchange.domain.InboundResult;
import multitool.exchange.domain.InternalState;
import multitool.exchange.domain.Job;
import multitool.exchange.domain.JobEvent;
import multitool.exchange.repo.InboundResultRepository;
import multitool.exchange.repo.JobEventRepository;
import multitool.exchange.repo.JobRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Отчёт строится только по подтверждённому исполнению (D02). */
@RestController
@RequestMapping("/api/operator/report")
public class ReportController {

  private final JobRepository jobs;
  private final JobEventRepository events;
  private final InboundResultRepository results;
  private final RoleResolver roles;

  public ReportController(
      JobRepository jobs,
      JobEventRepository events,
      InboundResultRepository results,
      RoleResolver roles) {
    this.jobs = jobs;
    this.events = events;
    this.results = results;
    this.roles = roles;
  }

  @GetMapping
  public ResponseEntity<?> completed(
      @RequestHeader(value = "X-User", required = false) String user) {
    Roles r = roles.resolve(user);
    if (r.isAnonymous()) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
          .body(Map.of("error", "не указан пользователь (X-User)"));
    }
    if (!r.isOperator()) {
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .body(Map.of("error", "нужна роль оператора"));
    }
    List<Map<String, Object>> rows =
        jobs.findAll().stream()
            .filter(j -> j.getInternalState() == InternalState.EXECUTED)
            .map(this::row)
            .toList();
    List<Map<String, Object>> declared =
        jobs.findAll().stream()
            .filter(j -> j.getInternalState() == InternalState.DECLARED_BY_OPERATOR)
            .map(
                j ->
                    Map.<String, Object>of(
                        "businessKey", j.getBusinessKey().toString(),
                        "title", j.getTitle(),
                        "note", "объявлено оператором, не подтверждено"))
            .toList();
    return ResponseEntity.ok(Map.of("executed", rows, "declaredNotConfirmed", declared));
  }

  private Map<String, Object> row(Job j) {
    Optional<InboundResult> last = lastResult(j);
    return Map.of(
        "businessKey", j.getBusinessKey().toString(),
        "title", j.getTitle(),
        "confirmedBy", confirmedBy(j).orElse("system"),
        "confirmedAt", confirmedAt(j).orElse(j.getTimeUpdated()).toString(),
        "acceptedSeqn", last.map(InboundResult::getAcceptedSeqn).orElse(0L),
        "resultStatus", last.map(InboundResult::getStatus).orElse(""),
        "events", events.findByJobIdOrderByTimeCreatedAsc(j.getId()).size());
  }

  private Optional<InboundResult> lastResult(Job job) {
    return results.findTopByJobIdOrderByAcceptedSeqnDesc(job.getId());
  }

  /** Кто подтвердил исполнение: система по результату внешней системы или оператор. */
  private Optional<String> confirmedBy(Job job) {
    return events.findByJobIdOrderByTimeCreatedAsc(job.getId()).stream()
        .filter(e -> JobEvent.Kind.RESULT_APPLIED.name().equals(e.getKind()))
        .reduce((first, second) -> second)
        .map(JobEvent::getActorId);
  }

  private Optional<Instant> confirmedAt(Job job) {
    return events.findByJobIdOrderByTimeCreatedAsc(job.getId()).stream()
        .filter(e -> JobEvent.Kind.RESULT_APPLIED.name().equals(e.getKind()))
        .reduce((first, second) -> second)
        .map(JobEvent::getTimeCreated);
  }
}
