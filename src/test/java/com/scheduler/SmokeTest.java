package com.scheduler;

import com.scheduler.worker.HandlerRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Boots the whole Spring context against H2. Fails fast if any bean wiring,
 * JPA mapping, or config binding is broken.
 */
@SpringBootTest
class SmokeTest {

    @Autowired
    HandlerRegistry handlers;

    @Test
    void contextLoads_andBuiltInHandlersRegistered() {
        assertThat(handlers.supportedTypes()).contains("LOG", "HTTP_CALL");
    }
}
