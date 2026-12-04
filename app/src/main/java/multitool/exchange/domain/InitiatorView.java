package multitool.exchange.domain;

/** Представление для инициатора. Может быть оптимистичным (ADR 0002). */
public enum InitiatorView {
  SENDING,
  DONE,
  NEEDS_ACTION,
  FAILED
}
