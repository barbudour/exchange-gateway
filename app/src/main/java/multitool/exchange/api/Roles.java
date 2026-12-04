package multitool.exchange.api;

import java.util.UUID;
import multitool.exchange.domain.AppUser;

/** Демонстрационное определение роли по заголовку X-User. Проверка — только на сервере (D07). */
record Roles(AppUser user) {

  static final String INITIATOR = "initiator";
  static final String OPERATOR = "operator";

  boolean isOperator() {
    return user != null && user.getRole() == AppUser.Role.OPERATOR;
  }

  boolean isInitiator() {
    return user != null && user.getRole() == AppUser.Role.INITIATOR;
  }

  String id() {
    return user == null ? null : user.getUsername();
  }

  UUID uuid(String raw) {
    try {
      return UUID.fromString(raw);
    } catch (RuntimeException e) {
      return null;
    }
  }
}
