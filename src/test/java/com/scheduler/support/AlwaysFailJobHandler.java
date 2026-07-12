package com.scheduler.support;

import com.scheduler.entity.Job;
import com.scheduler.worker.JobHandler;
import org.springframework.stereotype.Component;

/**
 * Test-only handler that always throws. Lives under src/test so it never
 * ships in the production jar, but is auto-discovered by HandlerRegistry
 * in any @SpringBootTest context, letting tests exercise the retry/DLQ
 * path deterministically instead of depending on flaky external calls.
 *
 * Payload: { "message": "<included in the thrown exception>" } (optional).
 */
@Component
public class AlwaysFailJobHandler implements JobHandler {

    @Override
    public String type() {
        return "ALWAYS_FAIL";
    }

    @Override
    public void execute(Job job) throws Exception {
        Object msg = job.getPayload() == null ? null : job.getPayload().get("message");
        throw new RuntimeException("simulated failure" + (msg != null ? ": " + msg : ""));
    }
}
