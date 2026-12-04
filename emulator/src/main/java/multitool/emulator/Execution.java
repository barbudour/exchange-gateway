package multitool.emulator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Журнал исполнений эмулятора: независимый источник правды (ADR 0003). */
@Entity
@Table(name = "execution")
public class Execution {

  public enum State {
    RECEIVED,
    EXECUTED,
    REJECTED
  }

  @Id private UUID id;

  @Column(name = "business_key", nullable = false, unique = true)
  private UUID businessKey;

  @Column(name = "delivery_id", nullable = false)
  private UUID deliveryId;

  @Column(name = "accepted_seqn", nullable = false)
  private long acceptedSeqn;

  @Column(nullable = false)
  private String state;

  @Column private String outcome;

  @Column(name = "received_at", nullable = false)
  private Instant receivedAt;

  @Column(name = "executed_at")
  private Instant executedAt;

  protected Execution() {}

  public static Execution received(UUID businessKey, UUID deliveryId, long seqn, Instant now) {
    Execution e = new Execution();
    e.id = UUID.randomUUID();
    e.businessKey = businessKey;
    e.deliveryId = deliveryId;
    e.acceptedSeqn = seqn;
    e.state = State.RECEIVED.name();
    e.receivedAt = now;
    return e;
  }

  public UUID getId() {
    return id;
  }

  public UUID getBusinessKey() {
    return businessKey;
  }

  public UUID getDeliveryId() {
    return deliveryId;
  }

  public long getAcceptedSeqn() {
    return acceptedSeqn;
  }

  public String getState() {
    return state;
  }

  public String getOutcome() {
    return outcome;
  }

  public Instant getReceivedAt() {
    return receivedAt;
  }

  public Instant getExecutedAt() {
    return executedAt;
  }

  public void executed(String outcome, Instant now) {
    this.state = State.EXECUTED.name();
    this.outcome = outcome;
    this.executedAt = now;
  }

  public void rejected(String reason, Instant now) {
    this.state = State.REJECTED.name();
    this.outcome = reason;
    this.executedAt = now;
  }
}
