package com.scheduler.worker;

import com.scheduler.config.AppProperties;
import com.scheduler.entity.Job;
import com.scheduler.service.JobExecutionService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.concurrent.*;

/**
 * In-process worker pool (Phase 1 & 2).
 *
 * In Phase 3 this becomes a separate process pulling from a queue, and in
 * Phase 5 it consumes from Kafka. Its public surface (submit(job, workerId))
 * stays the same so the poller doesn't have to change.
 */
@Slf4j
@Component
public class WorkerPool {

    private final AppProperties props;
    private final JobExecutionService execution;
    private ExecutorService executor;

    public WorkerPool(AppProperties props, JobExecutionService execution) {
        this.props = props;
        this.execution = execution;
    }

    @PostConstruct
    void start() {
        int size = props.getWorker().getPoolSize();
        // Bounded queue keeps memory predictable under load; caller-runs backpressure
        // means the poller thread absorbs the pressure rather than dropping jobs.
        this.executor = new ThreadPoolExecutor(
                size, size,
                60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(1024),
                r -> {
                    Thread t = new Thread(r);
                    t.setName("job-worker-" + t.getId());
                    t.setDaemon(false);
                    return t;
                },
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
        log.info("WorkerPool started with {} threads", size);
    }

    public void submit(Job job, String workerId) {
        executor.submit(() -> {
            try {
                execution.execute(job, workerId);
            } catch (Throwable t) {
                // Defensive: execute() already handles its own errors, but any
                // unchecked escape here would kill the worker thread silently.
                log.error("Unhandled error while executing job {}", job.getId(), t);
            }
        });
    }

    @PreDestroy
    void stop() {
        if (executor == null) return;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
        log.info("WorkerPool stopped");
    }
}
