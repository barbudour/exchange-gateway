package multitool.exchange.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Демонстрационный пользователь. Две роли, не более (D07). */
@Entity
@Table(name = "app_user")
public class AppUser {

  public enum Role {
    INITIATOR,
    OPERATOR
  }

  @Id private String username;

  @Column(name = "display_name", nullable = false)
  private String displayName;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private Role role;

  protected AppUser() {}

  public static AppUser of(String username, String displayName, Role role) {
    AppUser u = new AppUser();
    u.username = username;
    u.displayName = displayName;
    u.role = role;
    return u;
  }

  public String getUsername() {
    return username;
  }

  public String getDisplayName() {
    return displayName;
  }

  public Role getRole() {
    return role;
  }
}
