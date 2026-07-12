-- =====================================================================
-- Phase 1 schema. Columns for later phases (retry, worker) are included
-- up front so migrations stay simple as we grow.
-- =====================================================================

CREATE TABLE users (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    username        VARCHAR(64) NOT NULL UNIQUE,
    email           VARCHAR(255) NOT NULL UNIQUE,
    password_hash   VARCHAR(255) NOT NULL,
    role            VARCHAR(32)  NOT NULL DEFAULT 'USER',
    created_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB;

CREATE INDEX idx_users_username ON users(username);

-- ---------------------------------------------------------------------
-- jobs: the definition of a scheduled task.
--   job_type      -> which handler executes it (HTTP_CALL, SHELL, etc.)
--   payload       -> JSON args for the handler
--   scheduled_at  -> when to run next (null = run immediately once)
--   status        -> PENDING | RUNNING | SUCCESS | FAILED | DLQ | CANCELLED
-- ---------------------------------------------------------------------
CREATE TABLE jobs (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id          BIGINT NOT NULL,
    name             VARCHAR(255) NOT NULL,
    description      TEXT,
    job_type         VARCHAR(64)  NOT NULL,
    payload          JSON         NOT NULL,

    scheduled_at     TIMESTAMP NULL,       -- next fire time
    cron_expression  VARCHAR(128),         -- optional recurring (later phase)

    status           VARCHAR(32)  NOT NULL DEFAULT 'PENDING',

    -- Retry knobs (Phase 2). Safe defaults now.
    max_attempts     INT          NOT NULL DEFAULT 3,
    attempt_count    INT          NOT NULL DEFAULT 0,
    retry_delay_sec  INT          NOT NULL DEFAULT 10,

    -- Optimistic lock so two schedulers/workers don't race on the same row
    version          BIGINT       NOT NULL DEFAULT 0,

    -- Worker coordination (Phase 3/4). Null in Phase 1.
    locked_by        VARCHAR(128),
    locked_until     TIMESTAMP NULL,

    last_error       TEXT,
    created_at       TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at       TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,

    CONSTRAINT fk_jobs_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE INDEX idx_jobs_user_id      ON jobs(user_id);
CREATE INDEX idx_jobs_status       ON jobs(status);
CREATE INDEX idx_jobs_scheduled_at ON jobs(scheduled_at);
-- Poller-friendly composite index: "give me due, pending jobs"
CREATE INDEX idx_jobs_status_sched ON jobs(status, scheduled_at);

-- ---------------------------------------------------------------------
-- job_execution_history: append-only audit of every run attempt.
-- ---------------------------------------------------------------------
CREATE TABLE job_execution_history (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    job_id         BIGINT NOT NULL,
    attempt_number INT    NOT NULL,
    status         VARCHAR(32) NOT NULL,       -- RUNNING | SUCCESS | FAILED
    started_at     TIMESTAMP NOT NULL,
    finished_at    TIMESTAMP NULL,
    duration_ms    BIGINT,
    error_message  TEXT,
    worker_id      VARCHAR(128),
    created_at     TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_history_job FOREIGN KEY (job_id) REFERENCES jobs(id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE INDEX idx_history_job_id     ON job_execution_history(job_id);
CREATE INDEX idx_history_started_at ON job_execution_history(started_at);

-- ---------------------------------------------------------------------
-- failed_jobs: Dead Letter Queue (Phase 2).
-- A job lands here after max_attempts exhausted.
-- ---------------------------------------------------------------------
CREATE TABLE failed_jobs (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    job_id         BIGINT NOT NULL,
    payload        JSON   NOT NULL,
    last_error     TEXT,
    total_attempts INT    NOT NULL,
    failed_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_failed_jobs_job FOREIGN KEY (job_id) REFERENCES jobs(id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE INDEX idx_failed_jobs_job_id ON failed_jobs(job_id);
