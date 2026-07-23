package com.example.loadtest_demo.monitoring;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class DomainEventLogger {
    private static final Logger log = LoggerFactory.getLogger(DomainEventLogger.class);
    private final DomainEventCodec codec;
    private final RuntimeIdentity identity;

    public DomainEventLogger(DomainEventCodec codec, RuntimeIdentity identity) {
        this.codec = codec;
        this.identity = identity;
    }

    public void emit(String type, String phase, String testId, String testType,
            String eventStatus, Long durationMs, String message) {
        DomainEvent event = new DomainEvent(
                "1.0", type, phase, Instant.now(), testId, testType,
                identity.cluster(), identity.namespace(), identity.deployment(),
                identity.podName(), identity.kubeNode(), identity.host(),
                eventStatus, durationMs, message);
        log.info(codec.serialize(event));
    }
}
