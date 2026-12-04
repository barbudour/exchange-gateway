-- Журнал исполнений эмулятора: независимый источник правды (ADR 0003).
CREATE TABLE execution (
    id            uuid PRIMARY KEY,
    business_key  uuid        NOT NULL UNIQUE,
    delivery_id   uuid        NOT NULL,
    accepted_seqn bigint      NOT NULL,
    state         text        NOT NULL,
    outcome       text,
    received_at   timestamptz NOT NULL,
    executed_at   timestamptz,
    CONSTRAINT execution_state_check CHECK (state IN ('RECEIVED', 'EXECUTED', 'REJECTED'))
);

CREATE UNIQUE INDEX execution_seq_idx ON execution (accepted_seqn);

CREATE SEQUENCE accepted_seqn_seq;

-- Сценарии отказов: управляются из демо/тестов.
CREATE TABLE scenario (
    business_key uuid PRIMARY KEY,
    mode         text NOT NULL,
    delay_ms     integer NOT NULL DEFAULT 0,
    CONSTRAINT scenario_mode_check CHECK (mode IN (
        'NORMAL', 'UNAVAILABLE', 'LOSE_RESPONSE_AFTER_EXECUTION', 'DELAY', 'CONTENT_REJECT'
    ))
);
