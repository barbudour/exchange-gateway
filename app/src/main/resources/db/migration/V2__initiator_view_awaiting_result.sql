-- Витрина инициатора: заявление оператора не подтверждает исполнение (ADR 0002).
-- Значение AWAITING_RESULT было в enum, но отсутствовало в CHECK исходной схемы,
-- из-за чего объявление оператора падало на ограничении job_initiator_view_check.
ALTER TABLE job DROP CONSTRAINT job_initiator_view_check;

ALTER TABLE job
    ADD CONSTRAINT job_initiator_view_check CHECK (initiator_view IN (
        'SENDING', 'DONE', 'NEEDS_ACTION', 'FAILED', 'AWAITING_RESULT'
    ));
