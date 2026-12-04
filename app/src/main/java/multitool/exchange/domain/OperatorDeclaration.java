package multitool.exchange.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Заявление оператора «считать выполненным» без результата (ADR 0002). */
@Entity
@Table(name = "operator_declaration")
public class OperatorDeclaration {

  @Id private UUID id;

  @Column(name = "job_id", nullable = false)
  private UUID jobId;

  @Column(name = "operator_id", nullable = false)
  private String operatorId;

  @Column(nullable = false)
  private String reason;

  @Column(name = "time_created", nullable = false)
  private Instant timeCreated;

  protected OperatorDeclaration() {}

  public static OperatorDeclaration of(UUID jobId, String operatorId, String reason, Instant now) {
    OperatorDeclaration d = new OperatorDeclaration();
    d.id = UUID.randomUUID();
    d.jobId = jobId;
    d.operatorId = operatorId;
    d.reason = reason;
    d.timeCreated = now;
    return d;
  }

  public UUID getId() {
    return id;
  }

  public UUID getJobId() {
    return jobId;
  }

  public String getOperatorId() {
    return operatorId;
  }

  public String getReason() {
    return reason;
  }

  public Instant getTimeCreated() {
    return timeCreated;
  }
}
