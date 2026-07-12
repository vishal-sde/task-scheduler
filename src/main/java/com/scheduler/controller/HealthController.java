package com.scheduler.controller;

import com.scheduler.entity.JobStatus;
import com.scheduler.repository.JobRepository;
import com.scheduler.worker.HandlerRegistry;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Small API health and stats endpoints. The browser dashboard is served from
 * static resources at the application root.
 */
@RestController
public class HealthController {

    private final JobRepository jobRepo;
    private final HandlerRegistry handlers;

    public HealthController(JobRepository jobRepo, HandlerRegistry handlers) {
        this.jobRepo = jobRepo;
        this.handlers = handlers;
    }

    @GetMapping("/api/health")
    public Map<String, Object> health() {
        return Map.of(
                "service", "task-scheduler",
                "status", "OK",
                "docs", "/api/auth/register, /api/auth/login, /api/jobs"
        );
    }

    @GetMapping("/api/stats")
    public Map<String, Object> stats() {
        Map<String, Object> byStatus = new LinkedHashMap<>();
        for (JobStatus s : JobStatus.values()) {
            byStatus.put(s.name(), jobRepo.countByStatus(s));
        }
        return Map.of(
                "handlers", handlers.supportedTypes(),
                "jobsByStatus", byStatus
        );
    }
}
