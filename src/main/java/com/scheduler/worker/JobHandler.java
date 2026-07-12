package com.scheduler.worker;

import com.scheduler.entity.Job;

/**
 * Strategy interface: one implementation per job_type.
 *
 * Adding a new job type = drop a new @Component implementing this.
 * The HandlerRegistry auto-discovers it, so scheduler/worker code
 * never changes. In Phase 3+ workers run in a separate process but
 * still call handlers through this contract.
 */
public interface JobHandler {

    /** Discriminator that maps to Job.jobType. */
    String type();

    /**
     * Execute the job. Throwing an exception marks the attempt as FAILED
     * (which triggers retry logic in Phase 2). Return normally on success.
     */
    void execute(Job job) throws Exception;
}
