package multitool.exchange.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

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

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("emulator.base-url", () -> "http://localhost:9");
    registry.add("exchange.poll-delay-ms", () -> "3600000");
    registry.add("exchange.retry-delay-ms", () -> "3600000");
    if (System.getenv("TEST_DB_URL") != null) {
      registry.add("spring.datasource.url", () -> System.getenv("TEST_DB_URL"));
      registry.add("spring.datasource.username", () -> System.getenv("TEST_DB_USER"));
      registry.add("spring.datasource.password", () -> System.getenv("TEST_DB_PASSWORD"));
    }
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

  @Test
  void businessKeyUniquePerJobEvenWhenContentSame() {
    create("ivan", "Дубль по смыслу", false);
    create("ivan", "Дубль по смыслу", true);
    var keys = jobs.findAll().stream().map(j -> j.getBusinessKey()).distinct().count();
    assertThat(keys).isEqualTo(2);
  }

  @Test
  void unauthorisedRequestIsForbidden() {
    var res = rest.getForEntity("/api/initiator/jobs", Map.class);
    assertThat(res.getStatusCode().value()).isEqualTo(403);
  }
}
