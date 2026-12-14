-- Transactional outbox that is also the job queue: a job row is written in the same transaction
-- as the change that needs it, and workers claim ready rows with FOR UPDATE SKIP LOCKED.
-- Times are always the database's now(), never an application clock.
CREATE TABLE jobs (
    id            bigint       PRIMARY KEY,
    type          varchar(100) NOT NULL,
    payload       jsonb        NOT NULL,
    state         varchar(16)  NOT NULL,
    attempts      integer      NOT NULL DEFAULT 0,
    max_attempts  integer      NOT NULL,
    lease_seconds integer      NOT NULL,
    run_at        timestamptz  NOT NULL,
    lease_token   uuid,
    lease_until   timestamptz,
    last_error    text,
    traceparent   text,
    tracestate    text,
    created_at    timestamptz  NOT NULL,
    updated_at    timestamptz  NOT NULL,
    finished_at   timestamptz,
    CONSTRAINT ck_jobs_state CHECK (state IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'DEAD')),
    CONSTRAINT ck_jobs_attempts CHECK (attempts >= 0 AND max_attempts >= 1),
    CONSTRAINT ck_jobs_lease CHECK (lease_seconds >= 1)
) WITH (autovacuum_vacuum_scale_factor = 0.02, autovacuum_analyze_scale_factor = 0.02);

-- Claiming: ready pending jobs, oldest first.
CREATE INDEX ix_jobs_ready ON jobs (run_at) WHERE state = 'PENDING';
-- Lease sweeper: running jobs whose lease ran out.
CREATE INDEX ix_jobs_leased ON jobs (lease_until) WHERE state = 'RUNNING';
-- Metrics, requeue by type, retention.
CREATE INDEX ix_jobs_type_state ON jobs (type, state);
