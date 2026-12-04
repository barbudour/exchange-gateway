package multitool.emulator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Имитация «входящего результата» внешней системы. Приложение забирает их само. */
@Entity
@Table(name = "result_outbox")
public class ResultOutbox {

  @Id private UUID id;

  @Column(name = "business_key", nullable = false)
  private UUID businessKey;

  @Column(name = "delivery_id", nullable = false)
  private UUID deliveryId;

  @Column(name = "accepted_seqn", nullable = false)
  private long acceptedSeqn;

  @Column(nullable = false)
  private String status;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt;

  @Column(name = "claimed_at")
  private Instant claimedAt;

  protected ResultOutbox() {}

  public static ResultOutbox of(
      UUID businessKey, UUID deliveryId, long seqn, String status, Instant now) {
    ResultOutbox r = new ResultOutbox();
    r.id = UUID.randomUUID();
    r.businessKey = businessKey;
    r.deliveryId = deliveryId;
    r.acceptedSeqn = seqn;
    r.status = status;
    r.createdAt = now;
    return r;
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

  public String getStatus() {
    return status;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getClaimedAt() {
    return claimedAt;
  }

  public void claim(Instant now) {
    this.claimedAt = now;
  }
}
