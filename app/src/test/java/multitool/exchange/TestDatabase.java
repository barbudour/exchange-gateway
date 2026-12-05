package multitool.exchange;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Тестовая БД: если задан {@code TEST_DB_URL}, тесты идут в него (compose-контейнер, сервис CI),
 * иначе поднимается Testcontainers. В контейнере Testcontainers берёт docker-java 3.4.1 с API
 * 1.32, а Docker Engine 29.x требует не ниже 1.40, поэтому запуск — в Debian/Linux-образе с
 * актуальной docker-java (см. docs/quality-gates/GAPS.md).
 */
public final class TestDatabase {

  private static PostgreSQLContainer<?> container;

  private TestDatabase() {}

  public static synchronized void register(DynamicPropertyRegistry registry) {
    if (System.getenv("TEST_DB_URL") != null && !System.getenv("TEST_DB_URL").isBlank()) {
      return;
    }
    if (container == null) {
      container = new PostgreSQLContainer<>("postgres:16-alpine");
      container.start();
    }
    registry.add("spring.datasource.url", container::getJdbcUrl);
    registry.add("spring.datasource.username", container::getUsername);
    registry.add("spring.datasource.password", container::getPassword);
  }
}
