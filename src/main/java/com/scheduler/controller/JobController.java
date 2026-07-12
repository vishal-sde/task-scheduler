package com.scheduler.controller;

import com.scheduler.dto.JobDtos.*;
import com.scheduler.security.AuthenticatedUser;
import com.scheduler.service.HistoryService;
import com.scheduler.service.JobService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/jobs")
public class JobController {

    private final JobService jobService;
    private final HistoryService historyService;

    public JobController(JobService jobService, HistoryService historyService) {
        this.jobService = jobService;
        this.historyService = historyService;
    }

    @PostMapping
    public ResponseEntity<JobView> create(@AuthenticationPrincipal AuthenticatedUser me,
                                          @Valid @RequestBody CreateJobRequest req) {
        return ResponseEntity.ok(jobService.create(me.getId(), req));
    }

    @GetMapping
    public Page<JobView> list(@AuthenticationPrincipal AuthenticatedUser me,
                              @PageableDefault(size = 20, sort = "createdAt",
                                      direction = Sort.Direction.DESC) Pageable pageable) {
        return jobService.list(me.getId(), pageable);
    }

    @GetMapping("/{id}")
    public JobView get(@AuthenticationPrincipal AuthenticatedUser me, @PathVariable Long id) {
        return jobService.get(me.getId(), id);
    }

    @PutMapping("/{id}")
    public JobView update(@AuthenticationPrincipal AuthenticatedUser me,
                          @PathVariable Long id,
                          @Valid @RequestBody UpdateJobRequest req) {
        return jobService.update(me.getId(), id, req);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthenticatedUser me,
                                       @PathVariable Long id) {
        jobService.delete(me.getId(), id);
        return ResponseEntity.noContent().build();
    }

    /** Kick a job to run on the next poller tick. */
    @PostMapping("/{id}/run")
    public JobView runNow(@AuthenticationPrincipal AuthenticatedUser me, @PathVariable Long id) {
        return jobService.runNow(me.getId(), id);
    }

    @PostMapping("/{id}/cancel")
    public JobView cancel(@AuthenticationPrincipal AuthenticatedUser me, @PathVariable Long id) {
        return jobService.cancel(me.getId(), id);
    }

    @GetMapping("/{id}/history")
    public Page<ExecutionView> history(@AuthenticationPrincipal AuthenticatedUser me,
                                       @PathVariable Long id,
                                       @PageableDefault(size = 20) Pageable pageable) {
        return historyService.listForJob(me.getId(), id, pageable);
    }
}
