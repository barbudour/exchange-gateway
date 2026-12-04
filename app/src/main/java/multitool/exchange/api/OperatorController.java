package multitool.exchange.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import multitool.exchange.domain.DeliveryAttempt;
import multitool.exchange.domain.InternalState;
import multitool.exchange.domain.Job;
import multitool.exchange.domain.JobEvent;
import multitool.exchange.domain.JobTransitions;
import multitool.exchange.domain.OperatorDeclaration;
import multitool.exchange.exchange.ExchangeService;
import multitool.exchange.repo.DeliveryAttemptRepository;
import multitool.exchange.repo.JobEventRepository;
import multitool.exchange.repo.JobRepository;
import multitool.exchange.repo.OperatorDeclarationRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Операторская работа с обменом: очередь, попытки, повтор, объявление, сверка (D05–D08). */
@RestController
@RequestMapping("/api/operator")
public class OperatorController {

  private final JobRepository jobs;
  private final DeliveryAttemptRepository attempts;
  private final JobEventRepository events;
  private final OperatorDeclarationRepository declarations;
  private final ExchangeService exchange;
  private final RoleResolver roles;

  public OperatorController(
      JobRepository jobs,
      DeliveryAttemptRepository attempts,
      JobEventRepository events,
      OperatorDeclarationRepository declarations,
      ExchangeService exchange,
      RoleResolver roles) {
    this.jobs = jobs;
    this.attempts = attempts;
    this.events = events;
    this.declarations = declarations;
    this.exchange = exchange;
    this.roles = roles;
  }

  private ResponseEntity<?> requireOperator(String user) {
    Roles r = roles.resolve(user);
    if (r.isAnonymous()) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
          .body(Map.of("error", "не указан пользователь (X-User)"));
    }
    if (!r.isOperator()) {
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .body(Map.of("error", "нужна роль оператора"));
    }
    return null;
  }

  @GetMapping("/jobs")
  public ResponseEntity<?> queue(
      @RequestHeader(value = "X-User", required = false) String user,
      @RequestParam(required = false) String state) {
    ResponseEntity<?> denied = requireOperator(user);
    if (denied != null) {
      return denied;
    }
    List<Job> list = jobs.findAll();
    if (state != null && !state.isBlank()) {
      list = list.stream().filter(j -> j.getInternalState().name().equals(state)).toList();
    }
    return ResponseEntity.ok(
        list.stream()
            .map(
                j ->
                    Map.<String, Object>of(
                        "id", j.getId().toString(),
                        "businessKey", j.getBusinessKey().toString(),
                        "title", j.getTitle(),
                        "internalState", j.getInternalState().name(),
                        "initiatorView", j.getInitiatorView().name(),
                        "updatedAt", j.getTimeUpdated().toString()))
            .toList());
  }

  @GetMapping("/jobs/{id}")
  public ResponseEntity<?> detail(
      @RequestHeader(value = "X-User", required = false) String user, @PathVariable String id) {
    ResponseEntity<?> denied = requireOperator(user);
    if (denied != null) {
      return denied;
    }
    UUID uuid = parse(id);
    if (uuid == null) {
      return ResponseEntity.notFound().build();
    }
    var job = jobs.findById(uuid);
    if (job.isEmpty()) {
      return ResponseEntity.notFound().build();
    }
    Job j = job.get();
    List<Map<String, Object>> attemptRows =
        attempts.findByJobIdOrderByAttemptedAtDesc(uuid).stream()
            .map(
                a ->
                    Map.<String, Object>of(
                        "deliveryId", a.getDeliveryId().toString(),
                        "state", a.getState().name(),
                        "errorKind", a.getErrorKind() == null ? "" : a.getErrorKind().name(),
                        "responseCode", a.getResponseCode() == null ? 0 : a.getResponseCode(),
                        "attemptedAt", a.getAttemptedAt().toString()))
            .toList();
    List<Map<String, Object>> eventRows =
        events.findByJobIdOrderByTimeCreatedAsc(uuid).stream()
            .map(
                e ->
                    Map.<String, Object>of(
                        "kind", e.getKind(),
                        "actor", e.getActorId() == null ? "" : e.getActorId(),
                        "at", e.getTimeCreated().toString()))
            .toList();
    List<Map<String, Object>> declarationRows =
        declarations.findByJobIdOrderByTimeCreatedDesc(uuid).stream()
            .map(
                d ->
                    Map.<String, Object>of(
                        "operator",
                        d.getOperatorId(),
                        "reason",
                        d.getReason(),
                        "at",
                        d.getTimeCreated().toString()))
            .toList();
    return ResponseEntity.ok(
        Map.of(
            "id", j.getId().toString(),
            "businessKey", j.getBusinessKey().toString(),
            "title", j.getTitle(),
            "internalState", j.getInternalState().name(),
            "initiatorView", j.getInitiatorView().name(),
            "resultConfirmed", j.isResultConfirmed(),
            "attempts", attemptRows,
            "events", eventRows,
            "declarations", declarationRows));
  }

  @PostMapping("/jobs/{id}/retry")
  public ResponseEntity<?> retry(
      @RequestHeader(value = "X-User", required = false) String user, @PathVariable String id) {
    ResponseEntity<?> denied = requireOperator(user);
    if (denied != null) {
      return denied;
    }
    UUID uuid = parse(id);
    if (uuid == null || jobs.findById(uuid).isEmpty()) {
      return ResponseEntity.notFound().build();
    }
    events.save(JobEvent.of(uuid, JobEvent.Kind.OPERATOR_RETRY, user, "{}", Instant.now()));
    var outcome = exchange.send(uuid, user);
    return ResponseEntity.ok(Map.of("outcome", outcome.name()));
  }

  public record DeclareRequest(String reason) {}

  @PostMapping("/jobs/{id}/declare")
  @Transactional
  public ResponseEntity<?> declare(
      @RequestHeader(value = "X-User", required = false) String user,
      @PathVariable String id,
      @RequestBody(required = false) DeclareRequest req) {
    ResponseEntity<?> denied = requireOperator(user);
    if (denied != null) {
      return denied;
    }
    UUID uuid = parse(id);
    if (uuid == null) {
      return ResponseEntity.notFound().build();
    }
    var job = jobs.findById(uuid);
    if (job.isEmpty()) {
      return ResponseEntity.notFound().build();
    }
    Job j = job.get();
    boolean temporarySeen =
        attempts.findByJobIdOrderByAttemptedAtDesc(uuid).stream()
            .anyMatch(a -> a.getErrorKind() == DeliveryAttempt.ErrorKind.TEMPORARY);
    if (!temporarySeen) {
      return ResponseEntity.status(HttpStatus.CONFLICT)
          .body(Map.of("error", "объявление допустимо после неудачной отправки"));
    }
    if (j.getInternalState() == InternalState.EXECUTED) {
      return ResponseEntity.status(HttpStatus.CONFLICT)
          .body(Map.of("error", "исполнение уже подтверждено"));
    }
    Instant now = Instant.now();
    declarations.save(OperatorDeclaration.of(uuid, user, req == null ? "" : req.reason(), now));
    JobTransitions.declareByOperator(j, now);
    events.save(JobEvent.of(uuid, JobEvent.Kind.OPERATOR_DECLARED, user, "{}", now));
    return ResponseEntity.ok(
        Map.of(
            "internalState", j.getInternalState().name(),
            "declarations", declarations.findByJobIdOrderByTimeCreatedDesc(uuid).size()));
  }

  public record EditRequest(String title, Map<String, Object> payload) {}

  /** Правка содержания отклонённого задания (#8): правится только это задание, ключ не меняется. */
  @PostMapping("/jobs/{id}/content")
  @Transactional
  public ResponseEntity<?> editContent(
      @RequestHeader(value = "X-User", required = false) String user,
      @PathVariable String id,
      @RequestBody(required = false) EditRequest req) {
    ResponseEntity<?> denied = requireOperator(user);
    if (denied != null) {
      return denied;
    }
    UUID uuid = parse(id);
    if (uuid == null) {
      return ResponseEntity.notFound().build();
    }
    var found = jobs.findById(uuid);
    if (found.isEmpty()) {
      return ResponseEntity.notFound().build();
    }
    Job j = found.get();
    if (j.getInternalState() == InternalState.ACTION_REQUIRED
        && (req == null || req.title() == null || req.title().isBlank())) {
      return ResponseEntity.status(HttpStatus.BAD_REQUEST)
          .body(Map.of("error", "для правки отклонённого задания нужен заголовок"));
    }
    Instant now = Instant.now();
    if (!JobTransitions.backToProcessAfterEdit(j, now)) {
      return ResponseEntity.status(HttpStatus.CONFLICT)
          .body(Map.of("error", "исполнение уже подтверждено"));
    }
    if (req != null && req.title() != null && !req.title().isBlank()) {
      j.applyContentEdit(req.title(), InitiatorController.toJson(req.payload()), now);
    }
    jobs.save(j);
    events.save(
        JobEvent.of(
            uuid,
            JobEvent.Kind.CONTENT_EDITED,
            user,
            "{\"title\":\"" + j.getTitle().replace("\"", "\\\"") + "\"}",
            now));
    return ResponseEntity.ok(
        Map.of(
            "internalState", j.getInternalState().name(),
            "initiatorView", j.getInitiatorView().name(),
            "title", j.getTitle()));
  }

  /** Очередь расхождений (#10): задания, у которых сверка зафиксировала RECONCILED. */
  @GetMapping("/divergences")
  public ResponseEntity<?> divergences(
      @RequestHeader(value = "X-User", required = false) String user) {
    ResponseEntity<?> denied = requireOperator(user);
    if (denied != null) {
      return denied;
    }
    List<Map<String, Object>> rows =
        events.findByKindOrderByTimeCreatedAsc(JobEvent.Kind.RECONCILED.name()).stream()
            .map(
                e ->
                    Map.<String, Object>of(
                        "jobId", e.getJobId().toString(),
                        "at", e.getTimeCreated().toString(),
                        "details", e.getDetails()))
            .toList();
    return ResponseEntity.ok(Map.of("divergences", rows, "count", rows.size()));
  }

  @GetMapping("/jobs/{id}/reconcile")
  public ResponseEntity<?> reconcile(
      @RequestHeader(value = "X-User", required = false) String user, @PathVariable String id) {
    ResponseEntity<?> denied = requireOperator(user);
    if (denied != null) {
      return denied;
    }
    UUID uuid = parse(id);
    if (uuid == null || jobs.findById(uuid).isEmpty()) {
      return ResponseEntity.notFound().build();
    }
    return ResponseEntity.ok(exchange.reconcile(uuid));
  }

  private static UUID parse(String raw) {
    try {
      return UUID.fromString(raw);
    } catch (RuntimeException e) {
      return null;
    }
  }
}
