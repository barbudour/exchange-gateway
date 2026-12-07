-- Задание: единица поручения инициатора. business_key присваивается один раз и не меняется (ADR 0001).
CREATE TABLE job (
    id              uuid PRIMARY KEY,
    business_key    uuid        NOT NULL UNIQUE,
    initiator_id    text        NOT NULL,
    title           text        NOT NULL,
    payload         text        NOT NULL DEFAULT '{}',
    internal_state  text        NOT NULL,
    initiator_view  text        NOT NULL,
    result_confirmed boolean    NOT NULL DEFAULT false,
    time_created    timestamptz NOT NULL,
    time_updated    timestamptz NOT NULL,
    CONSTRAINT job_internal_state_check CHECK (internal_state IN (
        'ACCEPTED', 'IN_PROCESS', 'EXECUTED', 'DECLARED_BY_OPERATOR',
        'ACTION_REQUIRED', 'PERMANENT_ERROR'
    )),
    CONSTRAINT job_initiator_view_check CHECK (initiator_view IN (
        'SENDING', 'DONE', 'NEEDS_ACTION', 'FAILED'
    ))
);

CREATE INDEX job_initiator_idx ON job (initiator_id, time_created DESC);
CREATE INDEX job_state_idx ON job (internal_state, time_updated DESC);

-- Попытка доставки: delivery_id уникален, ссылается на задание (ADR 0001).
CREATE TABLE delivery_attempt (
    id            uuid PRIMARY KEY,
    job_id        uuid        NOT NULL REFERENCES job (id) ON DELETE CASCADE,
    delivery_id   uuid        NOT NULL UNIQUE,
    state         text        NOT NULL,
    attempted_at  timestamptz NOT NULL,
    finished_at   timestamptz,
    response_code integer,
    response_body text,
    error_kind    text,
    CONSTRAINT attempt_state_check CHECK (state IN (
        'PENDING', 'SENDING', 'SENT', 'ACCEPTED', 'FAILED', 'UNKNOWN'
    )),
    CONSTRAINT attempt_error_kind_check CHECK (error_kind IS NULL OR error_kind IN (
        'TEMPORARY', 'CONTENT_REJECTED', 'MALFORMED'
    ))
);

CREATE INDEX attempt_job_idx ON delivery_attempt (job_id, attempted_at DESC);

-- Журнал значимых изменений по заданию.
CREATE TABLE job_event (
    id          uuid PRIMARY KEY,
    job_id      uuid        NOT NULL REFERENCES job (id) ON DELETE CASCADE,
    kind        text        NOT NULL,
    actor_id    text,
    details     text        NOT NULL DEFAULT '{}',
    time_created timestamptz NOT NULL
);

CREATE INDEX job_event_job_idx ON job_event (job_id, time_created);

-- Входящий результат. Порядок применения — только по accepted_seqn (ADR 0003).
CREATE TABLE inbound_result (
    id            uuid PRIMARY KEY,
    job_id        uuid        NOT NULL REFERENCES job (id) ON DELETE CASCADE,
    delivery_id   uuid,
    accepted_seqn bigint      NOT NULL,
    status        text        NOT NULL,
    received_at   timestamptz NOT NULL,
    applied       boolean     NOT NULL DEFAULT false,
    late          boolean     NOT NULL DEFAULT false,
    body          text        NOT NULL DEFAULT '{}'
);

CREATE UNIQUE INDEX inbound_result_seq_idx ON inbound_result (job_id, accepted_seqn);

-- Объявление оператора: не исполнение (ADR 0002).
CREATE TABLE operator_declaration (
    id          uuid PRIMARY KEY,
    job_id      uuid        NOT NULL REFERENCES job (id) ON DELETE CASCADE,
    operator_id text        NOT NULL,
    reason      text        NOT NULL,
    time_created timestamptz NOT NULL
);

CREATE INDEX operator_declaration_job_idx ON operator_declaration (job_id);

-- Демонстрационные пользователи. Только две роли.
CREATE TABLE app_user (
    username text PRIMARY KEY,
    display_name text NOT NULL,
    role    text NOT NULL,
    CONSTRAINT app_user_role_check CHECK (role IN ('INITIATOR', 'OPERATOR'))
);

-- Демо-пользователи должны существовать в чистой базе: без них X-User даёт 401.
INSERT INTO app_user (username, display_name, role) VALUES
    ('ivan', 'Иван', 'INITIATOR'),
    ('ops',  'Оператор', 'OPERATOR');
