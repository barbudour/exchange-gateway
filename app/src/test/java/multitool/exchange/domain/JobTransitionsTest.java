package multitool.exchange.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/**
 * Шов 1: доменные правила без БД и HTTP. Проверяется наблюдаемое поведение машины состояний, а не
 * внутренние поля.
 */
class JobTransitionsTest {

  private static final Instant NOW = Instant.parse("2026-12-04T10:00:00Z");

  private static Job newJob() {
    return Job.create("ivan", null, "Задание", "{}", NOW);
  }

  @Test
  void newJobIsSendingForInitiator() {
    Job job = newJob();
    assertThat(job.getInternalState()).isEqualTo(InternalState.ACCEPTED);
    assertThat(job.getInitiatorView()).isEqualTo(InitiatorView.SENDING);
    assertThat(job.isResultConfirmed()).isFalse();
  }

  @Test
  void confirmationMakesDoneAndMarksResultConfirmed() {
    Job job = newJob();
    JobTransitions.confirmExecution(job, NOW);

    assertThat(job.getInternalState()).isEqualTo(InternalState.EXECUTED);
    assertThat(job.getInitiatorView()).isEqualTo(InitiatorView.DONE);
    assertThat(job.isResultConfirmed()).isTrue();
  }

  @Test
  void acceptedIsDoneForInitiatorOnceReceived() {
    // Расхождение #4: D02 требует «Выполнено» по факту получения от внешней системы.
    Job job = newJob();
    JobTransitions.markInProcess(job, NOW);

    assertThat(job.getInternalState()).isEqualTo(InternalState.IN_PROCESS);
    assertThat(job.getInitiatorView()).isEqualTo(InitiatorView.DONE);
    assertThat(job.isResultConfirmed()).isFalse();
  }

  @Test
  void operatorDeclarationIsNotExecution() {
    Job job = newJob();
    JobTransitions.declareByOperator(job, NOW);

    assertThat(job.getInternalState()).isEqualTo(InternalState.DECLARED_BY_OPERATOR);
    assertThat(job.isResultConfirmed()).isFalse();
    // Расхождение #2: заявление оператора не должно показывать «Выполнено» (ADR 0002).
    assertThat(job.getInitiatorView()).isEqualTo(InitiatorView.AWAITING_RESULT);
  }

  @Test
  void realResultOverridesOperatorDeclaration() {
    Job job = newJob();
    JobTransitions.declareByOperator(job, NOW);
    JobTransitions.confirmExecution(job, NOW);

    assertThat(job.getInternalState()).isEqualTo(InternalState.EXECUTED);
    assertThat(job.isResultConfirmed()).isTrue();
  }

  @Test
  void declarationDoesNotDowngradeConfirmedExecution() {
    Job job = newJob();
    JobTransitions.confirmExecution(job, NOW);
    JobTransitions.declareByOperator(job, NOW);

    assertThat(job.getInternalState()).isEqualTo(InternalState.EXECUTED);
  }

  @Test
  void contentRejectionAsksInitiatorForAction() {
    Job job = newJob();
    JobTransitions.markContentRejected(job, NOW);

    assertThat(job.getInternalState()).isEqualTo(InternalState.ACTION_REQUIRED);
    assertThat(job.getInitiatorView()).isEqualTo(InitiatorView.NEEDS_ACTION);
  }

  @Test
  void contentRejectionAfterExecutionIsIgnored() {
    Job job = newJob();
    JobTransitions.confirmExecution(job, NOW);
    JobTransitions.markContentRejected(job, NOW);

    assertThat(job.getInternalState()).isEqualTo(InternalState.EXECUTED);
  }

  @Test
  void malformedMessageIsPermanentError() {
    Job job = newJob();
    JobTransitions.markMalformed(job, NOW);

    assertThat(job.getInternalState()).isEqualTo(InternalState.PERMANENT_ERROR);
    assertThat(job.getInitiatorView()).isEqualTo(InitiatorView.FAILED);
  }

  @Test
  void businessKeyNeverChangesAcrossEdit() {
    Job job = newJob();
    var key = job.getBusinessKey();
    job.applyContentEdit("Другое", "{\"a\":1}", NOW);

    assertThat(job.getBusinessKey()).isEqualTo(key);
  }
}
