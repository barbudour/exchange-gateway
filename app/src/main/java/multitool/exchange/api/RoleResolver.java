package multitool.exchange.api;

import multitool.exchange.repo.AppUserRepository;
import org.springframework.stereotype.Component;

@Component
public class RoleResolver {

  private final AppUserRepository users;

  public RoleResolver(AppUserRepository users) {
    this.users = users;
  }

  public Roles resolve(String header) {
    if (header == null || header.isBlank()) {
      return new Roles(null);
    }
    return new Roles(users.findById(header.trim()).orElse(null));
  }
}
