package multitool.exchange.api;

import java.util.List;
import java.util.Map;
import multitool.exchange.domain.InternalState;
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
  private final RoleResolver roles;

  public ReportController(JobRepository jobs, JobEventRepository events, RoleResolver roles) {
    this.jobs = jobs;
    this.events = events;
    this.roles = roles;
  }

  @GetMapping
  public ResponseEntity<?> completed(
      @RequestHeader(value = "X-User", required = false) String user) {
    if (!roles.resolve(user).isOperator()) {
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .body(Map.of("error", "нужна роль оператора"));
    }
    List<Map<String, Object>> rows =
        jobs.findAll().stream()
            .filter(j -> j.getInternalState() == InternalState.EXECUTED)
            .map(
                j ->
                    Map.<String, Object>of(
                        "businessKey", j.getBusinessKey().toString(),
                        "title", j.getTitle(),
                        "confirmedBy", "system",
                        "confirmedAt", j.getTimeUpdated().toString(),
                        "events", events.findByJobIdOrderByTimeCreatedAsc(j.getId()).size()))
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
}
