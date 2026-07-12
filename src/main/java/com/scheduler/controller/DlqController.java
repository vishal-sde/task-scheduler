package com.scheduler.controller;

import com.scheduler.dto.FailedJobDtos.FailedJobView;
import com.scheduler.dto.JobDtos.JobView;
import com.scheduler.security.AuthenticatedUser;
import com.scheduler.service.DlqService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/**
 * Operator view of the DLQ: jobs that exhausted max_attempts. Scoped to the
 * caller's own jobs, same ownership model as JobController.
 */
@RestController
@RequestMapping("/api/failed-jobs")
public class DlqController {

    private final DlqService dlqService;

    public DlqController(DlqService dlqService) {
        this.dlqService = dlqService;
    }

    // No `sort` here on purpose: FailedJobRepository#findAllForUser already
    // has a hardcoded ORDER BY fj.failedAt DESC. Adding a Sort via the
    // Pageable would make Spring Data append a second ORDER BY clause to
    // the JPQL and throw at query time — same reason JobController#history
    // leaves its @PageableDefault unsorted.
    @GetMapping
    public Page<FailedJobView> list(@AuthenticationPrincipal AuthenticatedUser me,
                                    @PageableDefault(size = 20) Pageable pageable) {
        return dlqService.list(me.getId(), pageable);
    }

    /** Requeue a DLQ'd job: attempt_count resets, status -> PENDING, picked up on the next poll. */
    @PostMapping("/{id}/replay")
    public JobView replay(@AuthenticationPrincipal AuthenticatedUser me, @PathVariable Long id) {
        return dlqService.replay(me.getId(), id);
    }
}
