package com.scheduler;

import com.scheduler.entity.FailedJob;
import com.scheduler.entity.Job;
import com.scheduler.entity.JobStatus;
import com.scheduler.exception.ApiExceptions;
import com.scheduler.repository.FailedJobRepository;
import com.scheduler.repository.JobRepository;
import com.scheduler.service.DlqService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class DlqServiceTest {

    @Autowired JobRepository jobRepo;
    @Autowired FailedJobRepository failedJobRepo;
    @Autowired DlqService dlqService;

    @Test
    void listOnlyReturnsDlqEntriesOwnedByTheCallingUser() {
        Job mine = jobRepo.save(dlqJob(111L, "mine"));
        Job theirs = jobRepo.save(dlqJob(222L, "theirs"));
        failedJobRepo.save(FailedJob.builder().jobId(mine.getId())
                .payload(Map.of("k", "v")).lastError("boom").totalAttempts(3).build());
        failedJobRepo.save(FailedJob.builder().jobId(theirs.getId())
                .payload(Map.of("k", "v")).lastError("boom").totalAttempts(3).build());

        var page = dlqService.list(111L, PageRequest.of(0, 10));

        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getContent().get(0).jobId()).isEqualTo(mine.getId());
    }

    @Test
    void replayRequeuesJobAndRemovesItFromTheDlq() {
        Job job = jobRepo.save(dlqJob(333L, "dead job"));
        FailedJob parked = failedJobRepo.save(FailedJob.builder().jobId(job.getId())
                .payload(Map.of("message", "always dies"))
                .lastError("simulated failure").totalAttempts(2).build());

        var view = dlqService.replay(333L, parked.getId());

        assertThat(view.status()).isEqualTo(JobStatus.PENDING);
        assertThat(view.attemptCount()).isEqualTo(0);

        Job reloaded = jobRepo.findById(job.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(JobStatus.PENDING);
        assertThat(reloaded.getAttemptCount()).isEqualTo(0);
        assertThat(reloaded.getLastError()).isNull();
        assertThat(reloaded.getScheduledAt()).isNotNull();

        // Replaying pulls the row out of the DLQ.
        assertThat(failedJobRepo.findById(parked.getId())).isEmpty();
    }

    @Test
    void replayRejectsAJobThatIsNotCurrentlyInTheDlq() {
        Job job = jobRepo.save(Job.builder()
                .userId(444L)
                .name("already succeeded")
                .jobType("LOG")
                .payload(Map.of())
                .scheduledAt(Instant.now())
                .status(JobStatus.SUCCESS)
                .build());
        // A stray DLQ row pointing at a job that has since moved on.
        FailedJob stale = failedJobRepo.save(FailedJob.builder().jobId(job.getId())
                .payload(Map.of()).lastError("old error").totalAttempts(3).build());

        assertThatThrownBy(() -> dlqService.replay(444L, stale.getId()))
                .isInstanceOf(ApiExceptions.ConflictException.class);
    }

    @Test
    void replayOfAnotherUsersDlqEntryIsNotFound() {
        Job job = jobRepo.save(dlqJob(555L, "someone else's"));
        FailedJob parked = failedJobRepo.save(FailedJob.builder().jobId(job.getId())
                .payload(Map.of()).lastError("boom").totalAttempts(3).build());

        assertThatThrownBy(() -> dlqService.replay(999L, parked.getId()))
                .isInstanceOf(ApiExceptions.NotFoundException.class);
    }

    private static Job dlqJob(Long userId, String name) {
        return Job.builder()
                .userId(userId)
                .name(name)
                .jobType("ALWAYS_FAIL")
                .payload(Map.of("message", "always dies"))
                .scheduledAt(Instant.now())
                .maxAttempts(2)
                .attemptCount(2)
                .status(JobStatus.DLQ)
                .lastError("simulated failure")
                .build();
    }
}
