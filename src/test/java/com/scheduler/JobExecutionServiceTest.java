package com.scheduler;

import com.scheduler.entity.FailedJob;
import com.scheduler.entity.Job;
import com.scheduler.entity.JobStatus;
import com.scheduler.repository.FailedJobRepository;
import com.scheduler.repository.JobExecutionHistoryRepository;
import com.scheduler.repository.JobRepository;
import com.scheduler.service.JobExecutionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class JobExecutionServiceTest {

    @Autowired JobRepository jobRepo;
    @Autowired JobExecutionHistoryRepository historyRepo;
    @Autowired FailedJobRepository failedJobRepo;
    @Autowired JobExecutionService execution;

    @Test
    void executePersistsSuccessfulOutcomeAndHistory() {
        Job job = jobRepo.save(Job.builder()
                .userId(123L)
                .name("worker success")
                .jobType("LOG")
                .payload(Map.of("message", "ok"))
                .scheduledAt(Instant.now())
                .status(JobStatus.PENDING)
                .build());

        Job claimed = execution.claim(job, "test-worker");
        assertThat(jobRepo.findById(job.getId()).orElseThrow().getStatus())
                .isEqualTo(JobStatus.RUNNING);

        execution.execute(claimed, "test-worker");

        Job completed = jobRepo.findById(job.getId()).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(JobStatus.SUCCESS);
        assertThat(completed.getAttemptCount()).isEqualTo(1);
        assertThat(completed.getLockedBy()).isNull();
        assertThat(completed.getLockedUntil()).isNull();

        var history = historyRepo.findByJobIdOrderByStartedAtDesc(
                job.getId(), PageRequest.of(0, 10));
        assertThat(history.getContent()).hasSize(1);
        assertThat(history.getContent().get(0).getStatus()).isEqualTo(JobStatus.SUCCESS);
        assertThat(history.getContent().get(0).getAttemptNumber()).isEqualTo(1);
    }

    @Test
    void failureBelowMaxAttemptsReschedulesWithBackoffInsteadOfDlq() {
        Instant before = Instant.now();
        Job job = jobRepo.save(Job.builder()
                .userId(123L)
                .name("worker retry")
                .jobType("ALWAYS_FAIL")
                .payload(Map.of("message", "boom"))
                .scheduledAt(before)
                .maxAttempts(3)
                .status(JobStatus.PENDING)
                .build());

        Job claimed = execution.claim(job, "test-worker");
        execution.execute(claimed, "test-worker");

        Job afterFirstFailure = jobRepo.findById(job.getId()).orElseThrow();
        // attempt 1 of 3 failed -> back to PENDING (not DLQ), attempt_count bumped,
        // scheduled_at pushed out by backoff-seconds[0] (=1s in test config), error captured.
        assertThat(afterFirstFailure.getStatus()).isEqualTo(JobStatus.PENDING);
        assertThat(afterFirstFailure.getAttemptCount()).isEqualTo(1);
        assertThat(afterFirstFailure.getLastError()).contains("simulated failure");
        assertThat(afterFirstFailure.getLockedBy()).isNull();
        assertThat(afterFirstFailure.getLockedUntil()).isNull();
        assertThat(afterFirstFailure.getScheduledAt()).isAfter(before.plusSeconds(1).minusMillis(500));

        var history = historyRepo.findByJobIdOrderByStartedAtDesc(job.getId(), PageRequest.of(0, 10));
        assertThat(history.getContent()).hasSize(1);
        assertThat(history.getContent().get(0).getStatus()).isEqualTo(JobStatus.FAILED);
        assertThat(history.getContent().get(0).getAttemptNumber()).isEqualTo(1);

        // Not exhausted yet -> nothing in the DLQ.
        assertThat(failedJobRepo.findAllByOrderByFailedAtDesc(PageRequest.of(0, 10)).getContent())
                .noneMatch(fj -> fj.getJobId().equals(job.getId()));
    }

    @Test
    void exhaustingRetriesMovesJobToDlq() {
        Job job = jobRepo.save(Job.builder()
                .userId(123L)
                .name("worker exhausted")
                .jobType("ALWAYS_FAIL")
                .payload(Map.of("message", "always dies"))
                .scheduledAt(Instant.now())
                .maxAttempts(2)
                .status(JobStatus.PENDING)
                .build());

        // Attempt 1/2: fails, retried (still PENDING).
        Job claimed1 = execution.claim(job, "test-worker");
        execution.execute(claimed1, "test-worker");
        Job afterAttempt1 = jobRepo.findById(job.getId()).orElseThrow();
        assertThat(afterAttempt1.getStatus()).isEqualTo(JobStatus.PENDING);
        assertThat(afterAttempt1.getAttemptCount()).isEqualTo(1);

        // Attempt 2/2: fails, exhausts max_attempts -> DLQ.
        Job claimed2 = execution.claim(afterAttempt1, "test-worker");
        execution.execute(claimed2, "test-worker");

        Job afterAttempt2 = jobRepo.findById(job.getId()).orElseThrow();
        assertThat(afterAttempt2.getStatus()).isEqualTo(JobStatus.DLQ);
        assertThat(afterAttempt2.getAttemptCount()).isEqualTo(2);
        assertThat(afterAttempt2.getLastError()).contains("simulated failure");

        var history = historyRepo.findByJobIdOrderByStartedAtDesc(job.getId(), PageRequest.of(0, 10));
        assertThat(history.getContent()).hasSize(2);
        assertThat(history.getContent()).allMatch(h -> h.getStatus() == JobStatus.FAILED);
        assertThat(history.getContent().stream().map(h -> h.getAttemptNumber()).toList())
                .containsExactlyInAnyOrder(1, 2);

        List<FailedJob> dlq = failedJobRepo.findAllByOrderByFailedAtDesc(PageRequest.of(0, 10)).getContent();
        FailedJob parked = dlq.stream().filter(fj -> fj.getJobId().equals(job.getId())).findFirst()
                .orElseThrow(() -> new AssertionError("expected job to be parked in failed_jobs"));
        assertThat(parked.getTotalAttempts()).isEqualTo(2);
        assertThat(parked.getLastError()).contains("simulated failure");
        assertThat(parked.getPayload()).containsEntry("message", "always dies");
    }
}
