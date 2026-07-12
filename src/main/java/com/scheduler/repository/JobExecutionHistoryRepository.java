package com.scheduler.repository;

import com.scheduler.entity.JobExecutionHistory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface JobExecutionHistoryRepository extends JpaRepository<JobExecutionHistory, Long> {
    Page<JobExecutionHistory> findByJobIdOrderByStartedAtDesc(Long jobId, Pageable pageable);
}
