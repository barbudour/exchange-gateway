package multitool.exchange.domain;

import java.time.Instant;

/**
 * Единственный вход в изменения внутреннего состояния. Правила из ADR 0002: результат подтверждает
 * исполнение, объявление оператора — нет и результат перекрывает объявление.
 */
public final class JobTransitions {

  private JobTransitions() {}

  public static void markInProcess(Job job, Instant now) {
    if (job.getInternalState() == InternalState.EXECUTED
        || job.getInternalState() == InternalState.ACTION_REQUIRED) {
      return;
    }
    job.moveTo(InternalState.IN_PROCESS, now);
    job.refreshView();
  }

  public static void markContentRejected(Job job, Instant now) {
    if (job.getInternalState() == InternalState.EXECUTED) {
      return;
    }
    job.moveTo(InternalState.ACTION_REQUIRED, now);
    job.refreshView();
  }

  public static void markMalformed(Job job, Instant now) {
    if (job.getInternalState() == InternalState.EXECUTED) {
      return;
    }
    job.moveTo(InternalState.PERMANENT_ERROR, now);
    job.refreshView();
  }

  /** Подтверждённое исполнение: единственный путь в EXECUTED. */
  public static void confirmExecution(Job job, Instant now) {
    job.confirmResult();
    job.moveTo(InternalState.EXECUTED, now);
    job.refreshView();
  }

  /**
   * Отмена подтверждения пришедшим позже отказом (D04: «последнее пришедшее считается актуальным»).
   * Без неё подтверждение противоречило бы самому свежему результату.
   */
  public static void withdrawExecution(Job job, Instant now) {
    job.clearResultConfirmed();
    if (job.getInternalState() == InternalState.EXECUTED) {
      job.moveTo(InternalState.IN_PROCESS, now);
      job.refreshView();
    }
  }

  /** Заявление оператора: не исполнение; уже подтверждённое не понижается. */
  public static void declareByOperator(Job job, Instant now) {
    if (job.getInternalState() == InternalState.EXECUTED) {
      return;
    }
    job.moveTo(InternalState.DECLARED_BY_OPERATOR, now);
    job.refreshView();
  }

  /**
   * Правка содержания: подтверждённое исполнение не откатывается, правится только новое задание.
   */
  public static boolean backToProcessAfterEdit(Job job, Instant now) {
    if (job.getInternalState() == InternalState.EXECUTED) {
      return false;
    }
    job.moveTo(InternalState.ACCEPTED, now);
    job.refreshView();
    return true;
  }
}
