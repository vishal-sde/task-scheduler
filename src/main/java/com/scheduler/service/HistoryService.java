package com.scheduler.service;

import com.scheduler.dto.JobDtos.ExecutionView;
import com.scheduler.entity.Job;
import com.scheduler.exception.ApiExceptions;
import com.scheduler.repository.JobExecutionHistoryRepository;
import com.scheduler.repository.JobRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class HistoryService {

    private final JobRepository jobRepo;
    private final JobExecutionHistoryRepository historyRepo;

    public HistoryService(JobRepository jobRepo, JobExecutionHistoryRepository historyRepo) {
        this.jobRepo = jobRepo;
        this.historyRepo = historyRepo;
    }

    @Transactional(readOnly = true)
    public Page<ExecutionView> listForJob(Long userId, Long jobId, Pageable pageable) {
        Job j = jobRepo.findByIdAndUserId(jobId, userId)
                .orElseThrow(() -> new ApiExceptions.NotFoundException("Job not found: " + jobId));
        return historyRepo.findByJobIdOrderByStartedAtDesc(j.getId(), pageable)
                .map(ExecutionView::from);
    }
}
