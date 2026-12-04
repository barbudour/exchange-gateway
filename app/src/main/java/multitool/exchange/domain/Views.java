package multitool.exchange.domain;

/** Вычисление витрины инициатора из правдивого состояния (ADR 0002). */
final class Views {

  private Views() {}

  static InitiatorView of(Job job) {
    return switch (job.getInternalState()) {
      case EXECUTED -> InitiatorView.DONE;
      case DECLARED_BY_OPERATOR -> InitiatorView.AWAITING_RESULT;
      case ACTION_REQUIRED -> InitiatorView.NEEDS_ACTION;
      case PERMANENT_ERROR -> InitiatorView.FAILED;
      // D02: «Выполнено» показывается по факту подтверждения получения внешней системой,
      // то есть как только задание ушло в работу (ACCEPTED/IN_PROCESS → DELIVERY_ACCEPTED).
      case ACCEPTED, IN_PROCESS -> InitiatorView.DONE;
    };
  }
}
