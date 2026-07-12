package com.scheduler.worker.handlers;

import com.scheduler.entity.Job;
import com.scheduler.worker.JobHandler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Map;

/**
 * Fires an HTTP request as a job.
 * Payload:
 *   {
 *     "url":    "https://example.com/webhook",   (required)
 *     "method": "POST",                          (default GET)
 *     "body":   { ... }                          (optional JSON body)
 *   }
 * Non-2xx responses throw -> attempt marked FAILED -> retry engine kicks in.
 */
@Slf4j
@Component
public class HttpCallJobHandler implements JobHandler {

    private final RestClient rest = RestClient.builder().build();

    @Override public String type() { return "HTTP_CALL"; }

    @Override
    public void execute(Job job) throws Exception {
        Map<String, Object> p = job.getPayload();
        String url = (String) p.get("url");
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("payload.url is required for HTTP_CALL");
        }
        String methodStr = ((String) p.getOrDefault("method", "GET")).toUpperCase();
        HttpMethod method = HttpMethod.valueOf(methodStr);
        Object body = p.get("body");

        var spec = rest.method(method).uri(url);
        var response = (body == null)
                ? spec.retrieve().toBodilessEntity()
                : spec.body(body).retrieve().toBodilessEntity();

        log.info("[HTTP_CALL job id={}] {} {} -> {}", job.getId(), method, url, response.getStatusCode());
    }
}
