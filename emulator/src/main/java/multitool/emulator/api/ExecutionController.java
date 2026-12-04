package multitool.emulator.api;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import multitool.emulator.Execution;
import multitool.emulator.ExecutionRepository;
import multitool.emulator.ResultOutbox;
import multitool.emulator.ResultOutboxRepository;
import multitool.emulator.Scenario;
import multitool.emulator.ScenarioRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Контракт внешней системы: приём задания, управление сценарием и журнал исполнений.
 * Идемпотентность — по businessKey; новый deliveryId исполнение не дублирует (ADR 0001).
 */
@RestController
@RequestMapping
public class ExecutionController {

  private final ExecutionRepository executions;
  private final ScenarioRepository scenarios;
  private final ResultOutboxRepository outbox;

  @PersistenceContext private EntityManager em;

  public ExecutionController(
      ExecutionRepository executions, ScenarioRepository scenarios, ResultOutboxRepository outbox) {
    this.executions = executions;
    this.scenarios = scenarios;
    this.outbox = outbox;
  }

  public record SubmitRequest(
      UUID businessKey, UUID deliveryId, String title, Map<String, Object> payload) {}

  public record SubmitResponse(
      UUID businessKey, UUID deliveryId, long acceptedSeqn, String state, boolean duplicate) {}

  @PostMapping("/executions")
  @Transactional
  public ResponseEntity<?> submit(@RequestBody SubmitRequest req) {
    if (req.businessKey() == null || req.deliveryId() == null) {
      return ResponseEntity.badRequest()
          .body(Map.of("error", "businessKey и deliveryId обязательны"));
    }
    Scenario scenario = scenarios.findById(req.businessKey()).orElse(null);
    Scenario.Mode mode = scenario == null ? Scenario.Mode.NORMAL : scenario.getMode();

    if (mode == Scenario.Mode.UNAVAILABLE) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .body(Map.of("error", "внешняя система недоступна"));
    }
    if (mode == Scenario.Mode.DELAY && scenario != null) {
      sleep(scenario.getDelayMs());
    }

    var existing = executions.findByBusinessKey(req.businessKey());
    if (existing.isPresent()) {
      Execution e = existing.get();
      return ResponseEntity.ok(
          new SubmitResponse(
              e.getBusinessKey(), req.deliveryId(), e.getAcceptedSeqn(), e.getState(), true));
    }

    long seqn = nextSeqn();
    Execution e = Execution.received(req.businessKey(), req.deliveryId(), seqn, Instant.now());
    if (mode == Scenario.Mode.CONTENT_REJECT) {
      e.rejected("содержание отвергнуто", Instant.now());
      executions.save(e);
      outbox.save(
          ResultOutbox.of(e.getBusinessKey(), req.deliveryId(), seqn, "REJECTED", Instant.now()));
      return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
          .body(Map.of("error", "содержание отвергнуто", "acceptedSeqn", seqn));
    }
    e.executed("ok", Instant.now());
    executions.save(e);
    outbox.save(
        ResultOutbox.of(e.getBusinessKey(), req.deliveryId(), seqn, "EXECUTED", Instant.now()));

    if (mode == Scenario.Mode.LOSE_RESPONSE_AFTER_EXECUTION) {
      return new ResponseEntity<>(HttpStatus.GATEWAY_TIMEOUT);
    }
    return ResponseEntity.ok(
        new SubmitResponse(
            e.getBusinessKey(), req.deliveryId(), e.getAcceptedSeqn(), e.getState(), false));
  }

  /** Приложение забирает результаты само: эмулятор не знает адреса приложения. */
  @PostMapping("/results/pull")
  @Transactional
  public ResponseEntity<?> pull() {
    var pending = outbox.findByClaimedAtIsNullOrderByCreatedAtAsc();
    Instant now = Instant.now();
    var items =
        pending.stream()
            .map(
                r ->
                    Map.<String, Object>of(
                        "businessKey", r.getBusinessKey().toString(),
                        "deliveryId", r.getDeliveryId().toString(),
                        "acceptedSeqn", r.getAcceptedSeqn(),
                        "status", r.getStatus()))
            .toList();
    pending.forEach(r -> r.claim(now));
    outbox.saveAll(pending);
    return ResponseEntity.ok(items);
  }

  @GetMapping("/executions")
  public ResponseEntity<?> journal(@RequestParam UUID businessKey) {
    List<Execution> list = executions.findByBusinessKeyOrderByAcceptedSeqnAsc(businessKey);
    if (list.isEmpty()) {
      return ResponseEntity.ok(
          Map.of(
              "businessKey", businessKey, "executions", List.of(), "count", 0, "executedCount", 0));
    }
    var first = list.get(0);
    long executedCount =
        list.stream().filter(x -> Execution.State.EXECUTED.name().equals(x.getState())).count();
    return ResponseEntity.ok(
        Map.of(
            "businessKey", businessKey,
            "acceptedSeqn", first.getAcceptedSeqn(),
            "count", list.size(),
            "executedCount", executedCount,
            "executions",
                list.stream()
                    .map(
                        x ->
                            Map.of(
                                "acceptedSeqn", x.getAcceptedSeqn(),
                                "state", x.getState(),
                                "outcome", x.getOutcome() == null ? "" : x.getOutcome(),
                                "deliveryId", x.getDeliveryId()))
                    .toList()));
  }

  public record ScenarioRequest(UUID businessKey, String mode, Integer delayMs) {}

  @PostMapping("/scenarios")
  @Transactional
  public ResponseEntity<?> setScenario(@RequestBody ScenarioRequest req) {
    Scenario.Mode mode;
    try {
      mode = Scenario.Mode.valueOf(req.mode());
    } catch (RuntimeException ex) {
      return ResponseEntity.badRequest().body(Map.of("error", "неизвестный режим"));
    }
    Scenario s =
        scenarios
            .findById(req.businessKey())
            .orElseGet(() -> Scenario.of(req.businessKey(), mode, 0));
    s.setMode(mode, req.delayMs() == null ? 0 : req.delayMs());
    scenarios.save(s);
    return ResponseEntity.ok(Map.of("businessKey", req.businessKey(), "mode", mode.name()));
  }

  @GetMapping("/scenarios/{businessKey}")
  public ResponseEntity<?> getScenario(@PathVariable UUID businessKey) {
    return scenarios
        .findById(businessKey)
        .<ResponseEntity<?>>map(
            s ->
                ResponseEntity.ok(
                    Map.of(
                        "businessKey",
                        businessKey,
                        "mode",
                        s.getMode().name(),
                        "delayMs",
                        s.getDelayMs())))
        .orElseGet(() -> ResponseEntity.ok(Map.of("businessKey", businessKey, "mode", "NORMAL")));
  }

  private long nextSeqn() {
    return ((Number) em.createNativeQuery("SELECT nextval('accepted_seqn_seq')").getSingleResult())
        .longValue();
  }

  private static void sleep(int ms) {
    try {
      Thread.sleep(ms);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
