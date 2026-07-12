package com.scheduler.scheduler;

import com.scheduler.config.AppProperties;
import com.scheduler.entity.Job;
import com.scheduler.repository.JobRepository;
import com.scheduler.service.JobExecutionService;
import com.scheduler.worker.WorkerPool;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.net.InetAddress;
import java.time.Instant;
import java.util.List;

/**
 * The Phase 1 scheduler.
 *
 * Every `app.scheduler.poll-interval-ms` this bean runs a short transaction that:
 *   1. locks a batch of due PENDING jobs (FOR UPDATE SKIP LOCKED),
 *   2. hands each row to WorkerPool.submit(...) which flips it RUNNING and
 *      runs the handler on a background thread.
 *
 * Why polling instead of an in-JVM timer wheel?
 *   - It's stateless w.r.t. process restarts. The DB is the source of truth.
 *   - SKIP LOCKED makes it trivially safe to add more scheduler nodes later.
 *   - It's the exact same shape we'll reuse in Phase 5 by pointing the poller
 *     at Kafka instead of the DB.
 */
@Slf4j
@Component
public class JobPoller {

    private final JobRepository jobRepo;
    private final JobExecutionService execution;
    private final WorkerPool workerPool;
    private final AppProperties props;
    private final String nodeId;

    public JobPoller(JobRepository jobRepo,
                     JobExecutionService execution,
                     WorkerPool workerPool,
                     AppProperties props,
                     @Value("${spring.application.name:task-scheduler}") String appName) {
        this.jobRepo = jobRepo;
        this.execution = execution;
        this.workerPool = workerPool;
        this.props = props;
        this.nodeId = appName + "@" + hostname() + "#" + Long.toHexString(System.nanoTime());
    }

    @Scheduled(fixedDelayString = "${app.scheduler.poll-interval-ms:2000}")
    @Transactional
    public void pollOnce() {
        List<Job> due = jobRepo.findDueJobsForUpdate(Instant.now(), props.getScheduler().getBatchSize());
        if (due.isEmpty()) return;

        log.debug("Poller picked up {} due job(s)", due.size());
        for (Job job : due) {
            // Claim inside its own tx so RUNNING is visible immediately, then dispatch.
            Job claimed = execution.claim(job, nodeId);
            workerPool.submit(claimed, nodeId);
        }
    }

    private static String hostname() {
        try { return InetAddress.getLocalHost().getHostName(); }
        catch (Exception e) { return "unknown"; }
    }
}
