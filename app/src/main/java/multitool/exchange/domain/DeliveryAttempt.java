package multitool.exchange.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Одна отправка задания во внешнюю систему (ADR 0001). */
@Entity
@Table(name = "delivery_attempt")
public class DeliveryAttempt {

  public enum State {
    PENDING,
    SENDING,
    SENT,
    ACCEPTED,
    FAILED,
    UNKNOWN
  }

  public enum ErrorKind {
    TEMPORARY,
    CONTENT_REJECTED,
    MALFORMED
  }

  @Id private UUID id;

  @Column(name = "job_id", nullable = false)
  private UUID jobId;

  @Column(name = "delivery_id", nullable = false, unique = true)
  private UUID deliveryId;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private State state;

  @Column(name = "attempted_at", nullable = false)
  private Instant attemptedAt;

  @Column(name = "finished_at")
  private Instant finishedAt;

  @Column(name = "response_code")
  private Integer responseCode;

  @Column(name = "response_body")
  private String responseBody;

  @Enumerated(EnumType.STRING)
  @Column(name = "error_kind")
  private ErrorKind errorKind;

  protected DeliveryAttempt() {}

  public static DeliveryAttempt create(UUID jobId, UUID deliveryId, Instant now) {
    DeliveryAttempt a = new DeliveryAttempt();
    a.id = UUID.randomUUID();
    a.jobId = jobId;
    a.deliveryId = deliveryId;
    a.state = State.PENDING;
    a.attemptedAt = now;
    return a;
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

  public State getState() {
    return state;
  }

  public Instant getAttemptedAt() {
    return attemptedAt;
  }

  public Instant getFinishedAt() {
    return finishedAt;
  }

  public Integer getResponseCode() {
    return responseCode;
  }

  public String getResponseBody() {
    return responseBody;
  }

  public ErrorKind getErrorKind() {
    return errorKind;
  }

  public void markSending() {
    this.state = State.SENDING;
  }

  public void markAccepted(int code, String body, Instant now) {
    this.state = State.ACCEPTED;
    this.responseCode = code;
    this.responseBody = body;
    this.finishedAt = now;
  }

  public void markFailed(int code, String body, ErrorKind kind, Instant now) {
    this.state = State.FAILED;
    this.responseCode = code;
    this.responseBody = body;
    this.errorKind = kind;
    this.finishedAt = now;
  }

  public void markTemporary(ErrorKind kind, String body, Instant now) {
    this.state = State.FAILED;
    this.errorKind = kind;
    this.responseBody = body;
    this.finishedAt = now;
  }

  public void markUnknown(String body, Instant now) {
    this.state = State.UNKNOWN;
    this.responseBody = body;
    this.finishedAt = now;
  }
}
