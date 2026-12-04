package multitool.exchange.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** История значимых изменений по заданию: прослеживаемость (D07). */
@Entity
@Table(name = "job_event")
public class JobEvent {

  public enum Kind {
    CREATED,
    DELIVERY_STARTED,
    DELIVERY_ACCEPTED,
    DELIVERY_TEMPORARY,
    CONTENT_REJECTED,
    MALFORMED,
    RESULT_APPLIED,
    RESULT_LATE,
    OPERATOR_DECLARED,
    OPERATOR_RETRY,
    RECONCILED,
    CONTENT_EDITED
  }

  @Id private UUID id;

  @Column(name = "job_id", nullable = false)
  private UUID jobId;

  @Column(nullable = false)
  private String kind;

  @Column(name = "actor_id")
  private String actorId;

  @Column(nullable = false)
  private String details = "{}";

  @Column(name = "time_created", nullable = false)
  private Instant timeCreated;

  protected JobEvent() {}

  public static JobEvent of(UUID jobId, Kind kind, String actorId, String details, Instant now) {
    JobEvent e = new JobEvent();
    e.id = UUID.randomUUID();
    e.jobId = jobId;
    e.kind = kind.name();
    e.actorId = actorId;
    e.details = details == null ? "{}" : details;
    e.timeCreated = now;
    return e;
  }

  public UUID getId() {
    return id;
  }

  public UUID getJobId() {
    return jobId;
  }

  public String getKind() {
    return kind;
  }

  public String getActorId() {
    return actorId;
  }

  public String getDetails() {
    return details;
  }

  public Instant getTimeCreated() {
    return timeCreated;
  }
}
