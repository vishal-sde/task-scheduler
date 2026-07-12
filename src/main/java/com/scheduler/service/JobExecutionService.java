package com.scheduler.service;

import com.scheduler.config.AppProperties;
import com.scheduler.entity.FailedJob;
import com.scheduler.entity.Job;
import com.scheduler.entity.JobExecutionHistory;
import com.scheduler.entity.JobStatus;
import com.scheduler.repository.FailedJobRepository;
import com.scheduler.repository.JobExecutionHistoryRepository;
import com.scheduler.repository.JobRepository;
import com.scheduler.worker.HandlerRegistry;
import com.scheduler.worker.JobHandler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * The execution engine. Two responsibilities:
 *
 *   1. claim(job)   — transition PENDING -> RUNNING in its own transaction,
 *                     so the row is visibly reserved before we start work.
 *
 *   2. execute(job) — runs the handler OUTSIDE any DB transaction (jobs can
 *                     take seconds or minutes; we don't want to hold a
 *                     connection open), then persists the outcome.
 *
 * Retry policy (Phase 2, active now):
 *   - On failure: attempt_count++, back off according to app.retry.backoff-seconds,
 *     bump scheduled_at, and flip back to PENDING for the next poll cycle.
 *   - When attempt_count reaches max_attempts: park in failed_jobs (DLQ)
 *     and set status = DLQ.
 */
@Slf4j
@Service
public class JobExecutionService {

    private final JobRepository jobRepo;
    private final JobExecutionHistoryRepository historyRepo;
    private final FailedJobRepository failedRepo;
    private final HandlerRegistry handlers;
    private final AppProperties props;
    private final TransactionTemplate tx;

    public JobExecutionService(JobRepository jobRepo,
                               JobExecutionHistoryRepository historyRepo,
                               FailedJobRepository failedRepo,
                               HandlerRegistry handlers,
                               AppProperties props,
                               TransactionTemplate tx) {
        this.jobRepo = jobRepo;
        this.historyRepo = historyRepo;
        this.failedRepo = failedRepo;
        this.handlers = handlers;
        this.props = props;
        this.tx = tx;
    }

    /**
     * Marks a job RUNNING atomically. Uses REQUIRES_NEW so the claim is
     * committed before the (potentially long) execute() runs.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Job claim(Job job, String workerId) {
        job.setStatus(JobStatus.RUNNING);
        job.setLockedBy(workerId);
        job.setLockedUntil(Instant.now().plus(Duration.ofMinutes(5))); // stale-lock safeguard
        return jobRepo.save(job);
    }

    /**
     * Runs the job's handler and records the outcome.
     * Called AFTER claim() has committed.
     */
    public void execute(Job job, String workerId) {
        int attempt = job.getAttemptCount() + 1;
        Instant startedAt = Instant.now();

        JobHandler handler;
        try {
            handler = handlers.resolve(job.getJobType());
        } catch (Exception e) {
            recordOutcome(job, workerId, attempt, startedAt, false, e.getMessage());
            return;
        }

        try {
            handler.execute(job);
            recordOutcome(job, workerId, attempt, startedAt, true, null);
        } catch (Exception e) {
            log.warn("Job {} attempt {} failed: {}", job.getId(), attempt, e.toString());
            recordOutcome(job, workerId, attempt, startedAt, false, safeMessage(e));
        }
    }

    /**
     * Persists execution history + updates job status/retry fields in one tx.
     */
    private void recordOutcome(Job job, String workerId, int attempt,
                               Instant startedAt, boolean success, String errorMsg) {
        tx.executeWithoutResult(ignored -> {
            Instant finishedAt = Instant.now();
            long duration = Duration.between(startedAt, finishedAt).toMillis();

            // Append-only history row
            historyRepo.save(JobExecutionHistory.builder()
                    .jobId(job.getId())
                    .attemptNumber(attempt)
                    .status(success ? JobStatus.SUCCESS : JobStatus.FAILED)
                    .startedAt(startedAt)
                    .finishedAt(finishedAt)
                    .durationMs(duration)
                    .errorMessage(errorMsg)
                    .workerId(workerId)
                    .build());

            // Reload the job on the current tx to update it cleanly
            Job managed = jobRepo.findById(job.getId()).orElseThrow();
            managed.setAttemptCount(attempt);
            managed.setLockedBy(null);
            managed.setLockedUntil(null);

            if (success) {
                managed.setStatus(JobStatus.SUCCESS);
                managed.setLastError(null);
            } else {
                managed.setLastError(errorMsg);

                if (attempt >= managed.getMaxAttempts()) {
                    // DLQ time.
                    managed.setStatus(JobStatus.DLQ);
                    failedRepo.save(FailedJob.builder()
                            .jobId(managed.getId())
                            .payload(managed.getPayload())
                            .lastError(errorMsg)
                            .totalAttempts(attempt)
                            .build());
                    log.error("Job {} exhausted retries ({}), moved to DLQ", managed.getId(), attempt);
                } else {
                    // Schedule the next retry with backoff.
                    int delaySec = nextBackoffSeconds(attempt, managed.getRetryDelaySec());
                    managed.setScheduledAt(Instant.now().plusSeconds(delaySec));
                    managed.setStatus(JobStatus.PENDING);
                    log.info("Job {} will retry in {}s (attempt {}/{})",
                            managed.getId(), delaySec, attempt, managed.getMaxAttempts());
                }
            }
        });
    }

    /**
     * Picks the backoff for the given attempt from the configured schedule.
     * If the attempt index overflows the schedule, use the last value.
     * Falls back to the per-job retry_delay_sec when no schedule is configured.
     */
    private int nextBackoffSeconds(int attempt, int fallback) {
        List<Integer> schedule = props.getRetry().getBackoffSeconds();
        if (schedule == null || schedule.isEmpty()) return fallback;
        int idx = Math.min(attempt - 1, schedule.size() - 1);
        return schedule.get(idx);
    }

    private String safeMessage(Throwable t) {
        String m = t.getMessage();
        if (m == null) m = t.getClass().getSimpleName();
        return m.length() > 4000 ? m.substring(0, 4000) : m;
    }
}
