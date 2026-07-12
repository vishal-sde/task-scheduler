package com.scheduler.service;

import com.scheduler.dto.FailedJobDtos.FailedJobView;
import com.scheduler.dto.JobDtos.JobView;
import com.scheduler.entity.FailedJob;
import com.scheduler.entity.Job;
import com.scheduler.entity.JobStatus;
import com.scheduler.exception.ApiExceptions;
import com.scheduler.repository.FailedJobRepository;
import com.scheduler.repository.JobRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Operator-facing view onto the dead-letter queue, plus the "replay" action
 * that requeues a DLQ'd job for another attempt.
 *
 * Replay resets the job's attempt counter and clears its error so it looks,
 * from the poller's point of view, like a brand-new PENDING job — it will
 * be picked up on the next poll cycle. The failed_jobs row is removed once
 * replayed: if it fails again it will earn a fresh DLQ entry, so failed_jobs
 * always reflects jobs that are *currently* dead, not a permanent log (that's
 * what job_execution_history is for).
 */
@Service
public class DlqService {

    private final FailedJobRepository failedJobRepo;
    private final JobRepository jobRepo;

    public DlqService(FailedJobRepository failedJobRepo, JobRepository jobRepo) {
        this.failedJobRepo = failedJobRepo;
        this.jobRepo = jobRepo;
    }

    @Transactional(readOnly = true)
    public Page<FailedJobView> list(Long userId, Pageable pageable) {
        return failedJobRepo.findAllForUser(userId, pageable).map(FailedJobView::from);
    }

    @Transactional
    public JobView replay(Long userId, Long failedJobId) {
        FailedJob failedJob = failedJobRepo.findByIdForUser(failedJobId, userId)
                .orElseThrow(() -> new ApiExceptions.NotFoundException(
                        "DLQ entry not found: " + failedJobId));

        Job job = jobRepo.findByIdAndUserId(failedJob.getJobId(), userId)
                .orElseThrow(() -> new ApiExceptions.NotFoundException(
                        "Underlying job not found: " + failedJob.getJobId()));

        if (job.getStatus() != JobStatus.DLQ) {
            // The job could have been edited/replayed already and moved on;
            // don't silently resurrect it into a state it didn't ask for.
            throw new ApiExceptions.ConflictException(
                    "Job " + job.getId() + " is not in the DLQ (status=" + job.getStatus() + ")");
        }

        job.setStatus(JobStatus.PENDING);
        job.setScheduledAt(Instant.now());
        job.setAttemptCount(0);
        job.setLastError(null);

        failedJobRepo.delete(failedJob);

        return JobView.from(job);
    }
}
