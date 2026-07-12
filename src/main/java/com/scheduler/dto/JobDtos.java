package com.scheduler.dto;

import com.scheduler.entity.Job;
import com.scheduler.entity.JobExecutionHistory;
import com.scheduler.entity.JobStatus;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.Map;

public class JobDtos {

    public record CreateJobRequest(
            @NotBlank @Size(max = 255) String name,
            String description,
            @NotBlank @Size(max = 64) String jobType,
            Map<String, Object> payload,
            /** ISO-8601 UTC timestamp. Null = run immediately. */
            Instant scheduledAt,
            @Min(1) Integer maxAttempts,
            @Min(0) Integer retryDelaySec
    ) {}

    public record UpdateJobRequest(
            @Size(max = 255) String name,
            String description,
            Map<String, Object> payload,
            Instant scheduledAt,
            @Min(1) Integer maxAttempts,
            @Min(0) Integer retryDelaySec
    ) {}

    public record JobView(
            Long id,
            String name,
            String description,
            String jobType,
            Map<String, Object> payload,
            Instant scheduledAt,
            JobStatus status,
            Integer attemptCount,
            Integer maxAttempts,
            Integer retryDelaySec,
            String lastError,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static JobView from(Job j) {
            return new JobView(
                    j.getId(), j.getName(), j.getDescription(), j.getJobType(),
                    j.getPayload(), j.getScheduledAt(), j.getStatus(),
                    j.getAttemptCount(), j.getMaxAttempts(), j.getRetryDelaySec(),
                    j.getLastError(), j.getCreatedAt(), j.getUpdatedAt()
            );
        }
    }

    public record ExecutionView(
            Long id,
            Long jobId,
            Integer attemptNumber,
            JobStatus status,
            Instant startedAt,
            Instant finishedAt,
            Long durationMs,
            String errorMessage,
            String workerId
    ) {
        public static ExecutionView from(JobExecutionHistory h) {
            return new ExecutionView(
                    h.getId(), h.getJobId(), h.getAttemptNumber(), h.getStatus(),
                    h.getStartedAt(), h.getFinishedAt(), h.getDurationMs(),
                    h.getErrorMessage(), h.getWorkerId()
            );
        }
    }
}
