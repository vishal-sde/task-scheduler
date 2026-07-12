package com.scheduler.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Typed access to `app.*` config in application.yml.
 * Keeping this centralized makes it obvious where env vars flow in.
 */
@Component
@ConfigurationProperties(prefix = "app")
@Getter
@Setter
public class AppProperties {

    private Jwt jwt = new Jwt();
    private Scheduler scheduler = new Scheduler();
    private Worker worker = new Worker();
    private Retry retry = new Retry();

    @Getter @Setter
    public static class Jwt {
        private String secret;
        private long expirationMs;
        private String issuer;
    }

    @Getter @Setter
    public static class Scheduler {
        private long pollIntervalMs = 2000;
        private int batchSize = 20;
    }

    @Getter @Setter
    public static class Worker {
        private int poolSize = 4;
    }

    @Getter @Setter
    public static class Retry {
        private int maxAttempts = 3;
        private List<Integer> backoffSeconds = List.of(10, 30, 60);
    }
}
