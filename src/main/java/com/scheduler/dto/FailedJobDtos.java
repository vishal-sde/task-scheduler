package com.scheduler.dto;

import com.scheduler.entity.FailedJob;

import java.time.Instant;
import java.util.Map;

public class FailedJobDtos {

    public record FailedJobView(
            Long id,
            Long jobId,
            Map<String, Object> payload,
            String lastError,
            Integer totalAttempts,
            Instant failedAt
    ) {
        public static FailedJobView from(FailedJob fj) {
            return new FailedJobView(
                    fj.getId(), fj.getJobId(), fj.getPayload(),
                    fj.getLastError(), fj.getTotalAttempts(), fj.getFailedAt()
            );
        }
    }
}
