package com.scheduler.worker;

import com.scheduler.exception.ApiExceptions;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Discovers every JobHandler bean at startup and indexes them by type.
 * Fails fast if two handlers claim the same type.
 */
@Component
public class HandlerRegistry {

    private final Map<String, JobHandler> handlers;

    public HandlerRegistry(List<JobHandler> discovered) {
        this.handlers = discovered.stream().collect(Collectors.toMap(
                JobHandler::type,
                Function.identity(),
                (a, b) -> { throw new IllegalStateException(
                        "Duplicate JobHandler for type=" + a.type()); }
        ));
    }

    public JobHandler resolve(String type) {
        JobHandler h = handlers.get(type);
        if (h == null) {
            throw new ApiExceptions.BadRequestException("Unknown job_type: " + type
                    + ". Available: " + handlers.keySet());
        }
        return h;
    }

    public java.util.Set<String> supportedTypes() {
        return handlers.keySet();
    }
}
