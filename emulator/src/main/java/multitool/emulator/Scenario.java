package multitool.emulator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

/** Сценарий отказа для задания (D08). */
@Entity
@Table(name = "scenario")
public class Scenario {

  public enum Mode {
    NORMAL,
    UNAVAILABLE,
    LOSE_RESPONSE_AFTER_EXECUTION,
    DELAY,
    CONTENT_REJECT
  }

  @Id
  @Column(name = "business_key")
  private UUID businessKey;

  @Column(nullable = false)
  private String mode;

  @Column(name = "delay_ms", nullable = false)
  private int delayMs;

  protected Scenario() {}

  public static Scenario of(UUID businessKey, Mode mode, int delayMs) {
    Scenario s = new Scenario();
    s.businessKey = businessKey;
    s.mode = mode.name();
    s.delayMs = delayMs;
    return s;
  }

  public UUID getBusinessKey() {
    return businessKey;
  }

  public Mode getMode() {
    return Mode.valueOf(mode);
  }

  public int getDelayMs() {
    return delayMs;
  }

  public void setMode(Mode mode, int delayMs) {
    this.mode = mode.name();
    this.delayMs = delayMs;
  }
}
