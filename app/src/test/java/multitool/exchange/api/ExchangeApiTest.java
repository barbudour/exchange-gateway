package multitool.exchange.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import multitool.exchange.TestDatabase;
import multitool.exchange.domain.AppUser;
import multitool.exchange.repo.AppUserRepository;
import multitool.exchange.repo.DeliveryAttemptRepository;
import multitool.exchange.repo.JobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

/**
 * Шов 2: HTTP API приложения на реальной БД. Внешняя система заменена заглушкой-клиентом, но
 * правила (роли, дедупликация, отчёт) проверяются через публичный интерфейс.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import({ExchangeApiTest.EmulatorStubConfig.class})
class ExchangeApiTest {

  @Autowired private TestRestTemplate rest;
  @Autowired private AppUserRepository users;
  @Autowired private JobRepository jobs;
  @Autowired private DeliveryAttemptRepository attempts;
  @Autowired private multitool.exchange.exchange.ExchangeService exchange;

  @org.springframework.test.context.DynamicPropertySource
  static void dataSource(org.springframework.test.context.DynamicPropertyRegistry registry) {
    TestDatabase.register(registry);
    registry.add("emulator.base-url", () -> "http://localhost:9");
    registry.add("exchange.poll-delay-ms", () -> "3600000");
    registry.add("exchange.retry-delay-ms", () -> "3600000");
  }

  @org.springframework.boot.test.context.TestConfiguration
  static class EmulatorStubConfig {}

  @BeforeEach
  void seed() {
    if (users.findById("ivan").isEmpty()) {
      users.save(AppUser.of("ivan", "Иван", AppUser.Role.INITIATOR));
      users.save(AppUser.of("petr", "Пётр", AppUser.Role.INITIATOR));
      users.save(AppUser.of("ops", "Оператор", AppUser.Role.OPERATOR));
    }
    jobs.deleteAll();
    attempts.deleteAll();
  }

  /**
   * Отсутствие пользователя — это не «ошибка роли», а отсутствие аутентификации: README обещает
   * 401, поэтому запрос без {@code X-User} должен отличаться от запроса чужой роли (403).
   */
  @Test
  void missingUserIsUnauthorizedNotForbidden() {
    ResponseEntity<String> anonymous =
        rest.exchange(
            "/api/initiator/jobs",
            HttpMethod.GET,
            new HttpEntity<>(new HttpHeaders()),
            String.class);
    assertThat(anonymous.getStatusCode().value()).isEqualTo(401);

    ResponseEntity<String> wrongRole =
        rest.exchange(
            "/api/operator/divergences",
            HttpMethod.GET,
            new HttpEntity<>(as("ivan")),
            String.class);
    assertThat(wrongRole.getStatusCode().value()).isEqualTo(403);
  }

  private HttpHeaders as(String user) {
    HttpHeaders h = new HttpHeaders();
    h.set("X-User", user);
    h.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
    return h;
  }

  private ResponseEntity<Map> create(String user, String title, boolean confirm) {
    var body =
        Map.of(
            "title", title,
            "payload", Map.of("k", "v"),
            "confirmDuplicate", confirm);
    return rest.exchange(
        "/api/initiator/jobs", HttpMethod.POST, new HttpEntity<>(body, as(user)), Map.class);
  }

  @Test
  void initiatorCreatesJobAndSeesIt() {
    var created = create("ivan", "Задание 1", false);
    assertThat(created.getStatusCode().value()).isEqualTo(201);
    assertThat(created.getBody()).containsKey("id");

    var list =
        rest.exchange(
            "/api/initiator/jobs", HttpMethod.GET, new HttpEntity<>(as("ivan")), Map[].class);
    assertThat(list.getBody()).hasSize(1);
  }

  @Test
  void duplicateWithinWindowIsRejected() {
    assertThat(create("ivan", "Одинаково", false).getStatusCode().value()).isEqualTo(201);
    var second = create("ivan", "Одинаково", false);
    assertThat(second.getStatusCode().value()).isEqualTo(409);
    assertThat(second.getBody().get("similarJobId")).isNotNull();
  }

  @Test
  void confirmedDuplicateIsAllowed() {
    create("ivan", "Одинаково", false);
    var second = create("ivan", "Одинаково", true);
    assertThat(second.getStatusCode().value()).isEqualTo(201);
    assertThat(jobs.count()).isEqualTo(2);
  }

  @Test
  void initiatorDoesNotSeeOtherInitiatorsJobs() {
    create("ivan", "Моё", false);
    var list =
        rest.exchange(
            "/api/initiator/jobs", HttpMethod.GET, new HttpEntity<>(as("petr")), Map[].class);
    assertThat(list.getBody()).isEmpty();
  }

  @Test
  void initiatorCannotOpenOperatorQueue() {
    var res =
        rest.exchange(
            "/api/operator/jobs", HttpMethod.GET, new HttpEntity<>(as("ivan")), Map.class);
    assertThat(res.getStatusCode().value()).isEqualTo(403);
  }

  @Test
  void operatorCannotCreateJobs() {
    var res = create("ops", "Из оператора", false);
    assertThat(res.getStatusCode().value()).isEqualTo(403);
  }

  @Test
  void reportContainsOnlyConfirmedExecution() {
    create("ivan", "Первое", false);
    var report =
        rest.exchange(
            "/api/operator/report", HttpMethod.GET, new HttpEntity<>(as("ops")), Map.class);
    assertThat((java.util.List<?>) report.getBody().get("executed")).isEmpty();
  }

  /**
   * Расхождение #7: строка отчёта несёт, кто и когда подтвердил исполнение, какой accepted_seqn лёг
   * в основу и какой статус вернула внешняя система.
   */
  @Test
  void reportRowCarriesConfirmationFields() {
    create("ivan", "Исполненное", false);
    multitool.exchange.domain.Job job = jobs.findAll().get(0);
    multitool.exchange.exchange.ExchangeService.ApplyOutcome outcome =
        exchange.applyResult(job.getId(), 12L, "EXECUTED", "{}");
    assertThat(outcome).isEqualTo(multitool.exchange.exchange.ExchangeService.ApplyOutcome.APPLIED);
    assertThat(jobs.findById(job.getId()).orElseThrow().getInternalState())
        .isEqualTo(multitool.exchange.domain.InternalState.EXECUTED);

    var report =
        rest.exchange(
            "/api/operator/report", HttpMethod.GET, new HttpEntity<>(as("ops")), Map.class);

    java.util.List<Map<String, Object>> rows =
        (java.util.List<Map<String, Object>>) report.getBody().get("executed");
    assertThat(rows).hasSize(1);
    Map<String, Object> row = rows.get(0);
    assertThat(row.get("businessKey")).isEqualTo(job.getBusinessKey().toString());
    assertThat(row.get("confirmedBy")).isEqualTo("system");
    assertThat(row.get("confirmedAt")).isNotNull();
    assertThat(((Number) row.get("acceptedSeqn")).longValue()).isEqualTo(12L);
    assertThat(row.get("resultStatus")).isEqualTo("EXECUTED");
    assertThat(row.get("events")).isNotNull();
  }

  /** Расхождение #7: без результата отчёта нет — незавершённое не выдаётся за исполненное. */
  @Test
  void reportDoesNotConfirmWithoutResult() {
    create("ivan", "Неисполненное", false);

    var report =
        rest.exchange(
            "/api/operator/report", HttpMethod.GET, new HttpEntity<>(as("ops")), Map.class);

    assertThat((java.util.List<?>) report.getBody().get("executed")).isEmpty();
    assertThat(jobs.findAll().get(0).isResultConfirmed()).isFalse();
  }

  @Test
  void businessKeyUniquePerJobEvenWhenContentSame() {
    create("ivan", "Дубль по смыслу", false);
    create("ivan", "Дубль по смыслу", true);
    var keys = jobs.findAll().stream().map(j -> j.getBusinessKey()).distinct().count();
    assertThat(keys).isEqualTo(2);
  }

  @Test
  void callerCanPassItsOwnBusinessKey() {
    var key = java.util.UUID.randomUUID();
    var body =
        Map.of(
            "businessKey",
            key.toString(),
            "title",
            "Свой ключ",
            "payload",
            Map.of("k", "v"),
            "confirmDuplicate",
            false);
    var res =
        rest.exchange(
            "/api/initiator/jobs", HttpMethod.POST, new HttpEntity<>(body, as("ivan")), Map.class);
    assertThat(res.getStatusCode().value()).isEqualTo(201);
    assertThat(jobs.findAll().get(0).getBusinessKey()).isEqualTo(key);
  }

  @Test
  void malformedBusinessKeyIsRejected() {
    var body =
        Map.of("businessKey", "not-a-uuid", "title", "Кривой ключ", "confirmDuplicate", false);
    var res =
        rest.exchange(
            "/api/initiator/jobs", HttpMethod.POST, new HttpEntity<>(body, as("ivan")), Map.class);
    assertThat(res.getStatusCode().value()).isEqualTo(400);
  }

  @Test
  void divergenceQueueAnswersWithoutServerError() {
    // Страж #10: запрос уходит по HTTP, а не напрямую в репозиторий. Без этого обращение
    // к очереди падало на приведении параметра запроса к типу колонки kind.
    create("ivan", "Для очереди расхождений", true);
    var res =
        rest.exchange(
            "/api/operator/divergences", HttpMethod.GET, new HttpEntity<>(as("ops")), Map.class);
    assertThat(res.getStatusCode().value()).isEqualTo(200);
    assertThat(res.getBody()).containsKeys("divergences", "count");
  }

  @Test
  void contentEditAcceptsJsonPayloadAndKeepsBusinessKey() {
    var created = create("ivan", "Правка содержания", true);
    String id = String.valueOf(created.getBody().get("id"));
    // Витрина инициатора не отдаёт технические поля (D07) — ключ читаем из репозитория.
    // Сравниваем UUID с UUID: getBusinessKey() не возвращает строку.
    java.util.UUID key =
        jobs.findById(java.util.UUID.fromString(id)).orElseThrow().getBusinessKey();

    var res =
        rest.exchange(
            "/api/operator/jobs/" + id + "/content",
            HttpMethod.POST,
            new HttpEntity<>(Map.of("title", "Исправлено", "payload", Map.of("a", 2)), as("ops")),
            Map.class);

    assertThat(res.getStatusCode().value()).isEqualTo(200);
    var job = jobs.findById(java.util.UUID.fromString(id)).orElseThrow();
    assertThat(job.getTitle()).isEqualTo("Исправлено");
    assertThat(job.getPayload()).contains("\"a\"");
    assertThat(job.getBusinessKey()).isEqualTo(key);
  }

  @Test
  void contentEditIsOperatorOnly() {
    var created = create("ivan", "Правка не для инициатора", true);
    String id = String.valueOf(created.getBody().get("id"));
    var res =
        rest.exchange(
            "/api/operator/jobs/" + id + "/content",
            HttpMethod.POST,
            new HttpEntity<>(Map.of("title", "Нет"), as("ivan")),
            Map.class);
    assertThat(res.getStatusCode().value()).isEqualTo(403);
  }

  @Test
  void divergenceQueueIsOperatorOnly() {
    ResponseEntity<String> res =
        rest.exchange(
            "/api/operator/divergences",
            HttpMethod.GET,
            new HttpEntity<>(as("ivan")),
            String.class);
    assertThat(res.getStatusCode().value()).isEqualTo(403);
  }

  @Test
  void unauthorisedRequestClaimsAuthentication() {
    // README: «X-User» — 401; действие не по роли — 403. Тело без заголовка — это анонимный запрос.
    var res = rest.getForEntity("/api/initiator/jobs", Map.class);
    assertThat(res.getStatusCode().value()).isEqualTo(401);
  }
}
