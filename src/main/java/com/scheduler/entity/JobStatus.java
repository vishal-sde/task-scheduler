package com.scheduler.entity;

/**
 * Lifecycle of a job.
 * PENDING   -> waiting for its scheduled_at
 * RUNNING   -> a worker has claimed it and is executing
 * SUCCESS   -> completed successfully
 * FAILED    -> attempt failed; may retry (Phase 2)
 * DLQ       -> retries exhausted, parked in failed_jobs
 * CANCELLED -> user cancelled before it ran
 */
public enum JobStatus {
    PENDING,
    RUNNING,
    SUCCESS,
    FAILED,
    DLQ,
    CANCELLED
}
