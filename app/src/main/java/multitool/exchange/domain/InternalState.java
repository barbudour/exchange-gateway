package multitool.exchange.domain;

/** Правда о задании. Меняется только фактами исполнения (ADR 0002). */
public enum InternalState {
  ACCEPTED,
  IN_PROCESS,
  EXECUTED,
  DECLARED_BY_OPERATOR,
  ACTION_REQUIRED,
  PERMANENT_ERROR
}
