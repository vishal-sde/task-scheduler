package com.scheduler.service;

import com.scheduler.dto.JobDtos.*;
import com.scheduler.entity.Job;
import com.scheduler.entity.JobStatus;
import com.scheduler.exception.ApiExceptions;
import com.scheduler.repository.JobRepository;
import com.scheduler.worker.HandlerRegistry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;

/**
 * Job CRUD + user-facing actions (run now, cancel).
 * Execution itself lives in JobExecutionService — this class only mutates
 * job state and enforces ownership.
 */
@Service
public class JobService {

    private final JobRepository jobRepo;
    private final HandlerRegistry handlers;

    public JobService(JobRepository jobRepo, HandlerRegistry handlers) {
        this.jobRepo = jobRepo;
        this.handlers = handlers;
    }

    @Transactional
    public JobView create(Long userId, CreateJobRequest req) {
        // Validate handler exists early — better than failing at execution time.
        handlers.resolve(req.jobType());

        Job.JobBuilder b = Job.builder()
                .userId(userId)
                .name(req.name())
                .description(req.description())
                .jobType(req.jobType())
                .payload(req.payload() != null ? req.payload() : new HashMap<>())
                .scheduledAt(req.scheduledAt())
                .status(JobStatus.PENDING);

        if (req.maxAttempts()   != null) b.maxAttempts(req.maxAttempts());
        if (req.retryDelaySec() != null) b.retryDelaySec(req.retryDelaySec());

        return JobView.from(jobRepo.save(b.build()));
    }

    @Transactional(readOnly = true)
    public Page<JobView> list(Long userId, Pageable pageable) {
        return jobRepo.findByUserId(userId, pageable).map(JobView::from);
    }

    @Transactional(readOnly = true)
    public JobView get(Long userId, Long jobId) {
        return JobView.from(loadOwned(userId, jobId));
    }

    @Transactional
    public JobView update(Long userId, Long jobId, UpdateJobRequest req) {
        Job j = loadOwned(userId, jobId);
        // Guardrail: don't allow editing a job that's currently executing.
        if (j.getStatus() == JobStatus.RUNNING) {
            throw new ApiExceptions.ConflictException("Cannot edit a job while it is RUNNING");
        }
        if (req.name()          != null) j.setName(req.name());
        if (req.description()   != null) j.setDescription(req.description());
        if (req.payload()       != null) j.setPayload(req.payload());
        if (req.scheduledAt()   != null) j.setScheduledAt(req.scheduledAt());
        if (req.maxAttempts()   != null) j.setMaxAttempts(req.maxAttempts());
        if (req.retryDelaySec() != null) j.setRetryDelaySec(req.retryDelaySec());

        // If the job had previously failed and the user is editing it, treat it
        // as "please try again": reset to PENDING with a fresh attempt counter.
        if (j.getStatus() == JobStatus.FAILED || j.getStatus() == JobStatus.CANCELLED) {
            j.setStatus(JobStatus.PENDING);
            j.setAttemptCount(0);
            j.setLastError(null);
        }
        return JobView.from(j);
    }

    @Transactional
    public void delete(Long userId, Long jobId) {
        Job j = loadOwned(userId, jobId);
        // Hard delete cascades to execution history via FK ON DELETE CASCADE.
        jobRepo.delete(j);
    }

    /** "Run now": set scheduled_at=now so the poller picks it up next tick. */
    @Transactional
    public JobView runNow(Long userId, Long jobId) {
        Job j = loadOwned(userId, jobId);
        if (j.getStatus() == JobStatus.RUNNING) {
            throw new ApiExceptions.ConflictException("Job is already RUNNING");
        }
        j.setStatus(JobStatus.PENDING);
        j.setScheduledAt(Instant.now());
        j.setAttemptCount(0);
        j.setLastError(null);
        return JobView.from(j);
    }

    @Transactional
    public JobView cancel(Long userId, Long jobId) {
        Job j = loadOwned(userId, jobId);
        if (j.getStatus() == JobStatus.RUNNING || j.getStatus() == JobStatus.SUCCESS) {
            throw new ApiExceptions.ConflictException(
                    "Cannot cancel a job in status " + j.getStatus());
        }
        j.setStatus(JobStatus.CANCELLED);
        return JobView.from(j);
    }

    private Job loadOwned(Long userId, Long jobId) {
        return jobRepo.findByIdAndUserId(jobId, userId)
                .orElseThrow(() -> new ApiExceptions.NotFoundException("Job not found: " + jobId));
    }
}
