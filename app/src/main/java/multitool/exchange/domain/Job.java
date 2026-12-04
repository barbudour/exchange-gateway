package multitool.exchange.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Задание. Единица поручения инициатора; {@code businessKey} присвоен один раз навсегда (ADR 0001).
 */
@Entity
@Table(name = "job")
public class Job {

  @Id private UUID id;

  @Column(name = "business_key", nullable = false, unique = true)
  private UUID businessKey;

  @Column(name = "initiator_id", nullable = false)
  private String initiatorId;

  @Column(nullable = false)
  private String title;

  @Column(nullable = false)
  private String payload = "{}";

  @Enumerated(EnumType.STRING)
  @Column(name = "internal_state", nullable = false)
  private InternalState internalState;

  @Enumerated(EnumType.STRING)
  @Column(name = "initiator_view", nullable = false)
  private InitiatorView initiatorView;

  @Column(name = "result_confirmed", nullable = false)
  private boolean resultConfirmed;

  @Column(name = "time_created", nullable = false)
  private Instant timeCreated;

  @Column(name = "time_updated", nullable = false)
  private Instant timeUpdated;

  protected Job() {}

  public static Job create(
      String initiatorId, UUID businessKey, String title, String payload, Instant now) {
    Job job = new Job();
    job.id = UUID.randomUUID();
    job.businessKey = businessKey == null ? UUID.randomUUID() : businessKey;
    job.initiatorId = initiatorId;
    job.title = title;
    job.payload = payload == null ? "{}" : payload;
    job.internalState = InternalState.ACCEPTED;
    job.initiatorView = InitiatorView.SENDING;
    job.resultConfirmed = false;
    job.timeCreated = now;
    job.timeUpdated = now;
    return job;
  }

  public UUID getId() {
    return id;
  }

  public UUID getBusinessKey() {
    return businessKey;
  }

  public String getInitiatorId() {
    return initiatorId;
  }

  public String getTitle() {
    return title;
  }

  public String getPayload() {
    return payload;
  }

  public InternalState getInternalState() {
    return internalState;
  }

  public InitiatorView getInitiatorView() {
    return initiatorView;
  }

  public boolean isResultConfirmed() {
    return resultConfirmed;
  }

  public Instant getTimeCreated() {
    return timeCreated;
  }

  public Instant getTimeUpdated() {
    return timeUpdated;
  }

  public void touch(Instant now) {
    this.timeUpdated = now;
  }

  /** Внутреннее состояние меняется только через {@link JobTransitions}. */
  void moveTo(InternalState state, Instant now) {
    this.internalState = state;
    this.timeUpdated = now;
  }

  void refreshView() {
    this.initiatorView = Views.of(this);
  }

  void confirmResult() {
    this.resultConfirmed = true;
  }

  void clearResultConfirmed() {
    this.resultConfirmed = false;
  }

  public void applyContentEdit(String title, String payload, Instant now) {
    this.title = title;
    this.payload = payload == null ? "{}" : payload;
    this.timeUpdated = now;
  }
}
