package multitool.exchange.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Полученный результат. Порядок применения — по accepted_seqn (ADR 0003). */
@Entity
@Table(name = "inbound_result")
public class InboundResult {

  @Id private UUID id;

  @Column(name = "job_id", nullable = false)
  private UUID jobId;

  @Column(name = "delivery_id")
  private UUID deliveryId;

  @Column(name = "accepted_seqn", nullable = false)
  private long acceptedSeqn;

  @Column(nullable = false)
  private String status;

  @Column(name = "received_at", nullable = false)
  private Instant receivedAt;

  @Column(nullable = false)
  private boolean applied;

  @Column(nullable = false)
  private boolean late;

  @Column(nullable = false)
  private String body = "{}";

  protected InboundResult() {}

  public static InboundResult of(
      UUID jobId, UUID deliveryId, long acceptedSeqn, String status, String body, Instant now) {
    InboundResult r = new InboundResult();
    r.id = UUID.randomUUID();
    r.jobId = jobId;
    r.deliveryId = deliveryId;
    r.acceptedSeqn = acceptedSeqn;
    r.status = status;
    r.body = body == null ? "{}" : body;
    r.receivedAt = now;
    return r;
  }

  public UUID getId() {
    return id;
  }

  public UUID getJobId() {
    return jobId;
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

  public Instant getReceivedAt() {
    return receivedAt;
  }

  public boolean isApplied() {
    return applied;
  }

  public boolean isLate() {
    return late;
  }

  public String getBody() {
    return body;
  }

  public void markApplied() {
    this.applied = true;
  }

  public void markLate() {
    this.late = true;
  }
}
