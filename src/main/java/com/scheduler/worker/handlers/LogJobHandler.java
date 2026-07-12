package com.scheduler.worker.handlers;

import com.scheduler.entity.Job;
import com.scheduler.worker.JobHandler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Simple built-in handler for demos/tests.
 * Payload: { "message": "hello" }.
 */
@Slf4j
@Component
public class LogJobHandler implements JobHandler {
    @Override public String type() { return "LOG"; }

    @Override
    public void execute(Job job) {
        Object msg = job.getPayload().getOrDefault("message", "(no message)");
        log.info("[LOG job id={}] {}", job.getId(), msg);
    }
}
