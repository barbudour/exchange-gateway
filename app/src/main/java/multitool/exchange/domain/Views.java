package multitool.exchange.domain;

/** Вычисление витрины инициатора из правдивого состояния (ADR 0002). */
final class Views {

  private Views() {}

  static InitiatorView of(Job job) {
    return switch (job.getInternalState()) {
      case EXECUTED, DECLARED_BY_OPERATOR -> InitiatorView.DONE;
      case ACTION_REQUIRED -> InitiatorView.NEEDS_ACTION;
      case PERMANENT_ERROR -> InitiatorView.FAILED;
      case ACCEPTED, IN_PROCESS -> InitiatorView.SENDING;
    };
  }
}
