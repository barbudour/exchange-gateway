package multitool.exchange.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import multitool.exchange.domain.DeliveryAttempt;
import multitool.exchange.domain.Job;
import multitool.exchange.exchange.ExchangeService;
import multitool.exchange.repo.DeliveryAttemptRepository;
import multitool.exchange.repo.JobEventRepository;
import multitool.exchange.repo.JobRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Витрина инициатора: только свои задания и без технических полей (D07). */
@RestController
@RequestMapping("/api/initiator")
public class InitiatorController {

  private final JobRepository jobs;
  private final DeliveryAttemptRepository attempts;
  private final JobEventRepository events;
  private final ExchangeService exchange;
  private final RoleResolver roles;

  public InitiatorController(
      JobRepository jobs,
      DeliveryAttemptRepository attempts,
      JobEventRepository events,
      ExchangeService exchange,
      RoleResolver roles) {
    this.jobs = jobs;
    this.attempts = attempts;
    this.events = events;
    this.exchange = exchange;
    this.roles = roles;
  }

  public record CreateRequest(
      String businessKey, String title, Map<String, Object> payload, Boolean confirmDuplicate) {}

  @PostMapping("/jobs")
  public ResponseEntity<?> create(
      @RequestHeader(value = "X-User", required = false) String user,
      @RequestBody CreateRequest req) {
    Roles r = roles.resolve(user);
    if (r.isAnonymous()) {
      return unauthorized();
    }
    if (!r.isInitiator()) {
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .body(Map.of("error", "нужна роль инициатора"));
    }
    if (req.title() == null || req.title().isBlank()) {
      return ResponseEntity.badRequest().body(Map.of("error", "title обязателен"));
    }
    String payload = toJson(req.payload());
    if (!Boolean.TRUE.equals(req.confirmDuplicate())) {
      var dup = exchange.findRecentDuplicate(r.id(), req.title(), payload, 30);
      if (dup.isPresent()) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
            .body(
                Map.of(
                    "error",
                    "похожее задание создано недавно",
                    "similarJobId",
                    dup.get().getId().toString()));
      }
    }
    UUID businessKey = null;
    if (req.businessKey() != null && !req.businessKey().isBlank()) {
      try {
        businessKey = UUID.fromString(req.businessKey().trim());
      } catch (IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("error", "businessKey не UUID"));
      }
    }
    Job job = exchange.create(r.id(), businessKey, req.title(), payload);
    exchange.send(job.getId(), r.id());
    return ResponseEntity.status(HttpStatus.CREATED).body(view(job.getId()));
  }

  @GetMapping("/jobs")
  public ResponseEntity<?> list(@RequestHeader(value = "X-User", required = false) String user) {
    Roles r = roles.resolve(user);
    if (r.isAnonymous()) {
      return unauthorized();
    }
    if (!r.isInitiator()) {
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .body(Map.of("error", "нужна роль инициатора"));
    }
    return ResponseEntity.ok(
        jobs.findByInitiatorIdOrderByTimeCreatedDesc(r.id()).stream()
            .map(j -> view(j.getId()))
            .toList());
  }

  @GetMapping("/jobs/{id}")
  public ResponseEntity<?> one(
      @RequestHeader(value = "X-User", required = false) String user, @PathVariable String id) {
    Roles r = roles.resolve(user);
    if (r.isAnonymous()) {
      return unauthorized();
    }
    if (!r.isInitiator()) {
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .body(Map.of("error", "нужна роль инициатора"));
    }
    UUID uuid = r.uuid(id);
    if (uuid == null) {
      return ResponseEntity.notFound().build();
    }
    return jobs.findById(uuid)
        .filter(j -> j.getInitiatorId().equals(r.id()))
        .<ResponseEntity<?>>map(j -> ResponseEntity.ok(view(j.getId())))
        .orElseGet(() -> ResponseEntity.notFound().build());
  }

  @GetMapping("/jobs/{id}/history")
  public ResponseEntity<?> history(
      @RequestHeader(value = "X-User", required = false) String user, @PathVariable String id) {
    Roles r = roles.resolve(user);
    if (r.isAnonymous()) {
      return unauthorized();
    }
    if (!r.isInitiator()) {
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .body(Map.of("error", "нужна роль инициатора"));
    }
    UUID uuid = r.uuid(id);
    if (uuid == null) {
      return ResponseEntity.notFound().build();
    }
    var job = jobs.findById(uuid).filter(j -> j.getInitiatorId().equals(r.id()));
    if (job.isEmpty()) {
      return ResponseEntity.notFound().build();
    }
    List<Map<String, Object>> history =
        events.findByJobIdOrderByTimeCreatedAsc(uuid).stream()
            .filter(e -> isInitiatorVisible(e.getKind()))
            .map(
                e ->
                    Map.<String, Object>of(
                        "at", e.getTimeCreated().toString(),
                        "text", human(e.getKind())))
            .toList();
    List<Map<String, Object>> attemptsShort =
        attempts.findByJobIdOrderByAttemptedAtDesc(uuid).stream()
            .map(
                a ->
                    Map.<String, Object>of(
                        "at", a.getAttemptedAt().toString(),
                        "state", shortState(a)))
            .toList();
    return ResponseEntity.ok(Map.of("history", history, "attempts", attemptsShort));
  }

  private Map<String, Object> view(UUID jobId) {
    Job j = jobs.findById(jobId).orElseThrow();
    return Map.of(
        "id", j.getId().toString(),
        "title", j.getTitle(),
        "view", j.getInitiatorView().name(),
        "resultConfirmed", j.isResultConfirmed(),
        "createdAt", j.getTimeCreated().toString(),
        "updatedAt", Instant.now().toString());
  }

  private static boolean isInitiatorVisible(String kind) {
    return switch (kind) {
      case "CREATED",
              "DELIVERY_STARTED",
              "DELIVERY_ACCEPTED",
              "CONTENT_REJECTED",
              "RESULT_APPLIED",
              "OPERATOR_DECLARED",
              "CONTENT_EDITED" ->
          true;
      default -> false;
    };
  }

  private static String human(String kind) {
    return switch (kind) {
      case "CREATED" -> "Задание создано";
      case "DELIVERY_STARTED" -> "Отправлено во внешнюю систему";
      case "DELIVERY_ACCEPTED" -> "Внешняя система приняла задание";
      case "CONTENT_REJECTED" -> "Нужно исправить данные задания";
      case "RESULT_APPLIED" -> "Получен результат выполнения";
      case "OPERATOR_DECLARED" -> "Оператор отметил выполнение без результата";
      case "CONTENT_EDITED" -> "Данные задания исправлены";
      default -> kind;
    };
  }

  private static String shortState(DeliveryAttempt a) {
    return switch (a.getState()) {
      case ACCEPTED -> "Принято";
      case FAILED ->
          a.getErrorKind() == DeliveryAttempt.ErrorKind.CONTENT_REJECTED
              ? "Отклонено по содержанию"
              : "Неудачная попытка";
      case UNKNOWN -> "Без ответа";
      default -> "Отправляется";
    };
  }

  static String toJson(Map<String, Object> payload) {
    if (payload == null || payload.isEmpty()) {
      return "{}";
    }
    StringBuilder sb = new StringBuilder("{");
    boolean first = true;
    for (var e : payload.entrySet()) {
      if (!first) {
        sb.append(',');
      }
      first = false;
      sb.append('"')
          .append(e.getKey().replace("\"", "\\\""))
          .append("\":\"")
          .append(String.valueOf(e.getValue()).replace("\"", "\\\""))
          .append('"');
    }
    return sb.append('}').toString();
  }

  private ResponseEntity<?> unauthorized() {
    return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
        .body(Map.of("error", "не указан пользователь (X-User)"));
  }
}
