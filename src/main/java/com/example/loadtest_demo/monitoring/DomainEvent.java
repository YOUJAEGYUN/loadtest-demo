package com.example.loadtest_demo.monitoring;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record DomainEvent(
        String schemaVersion,
        String eventType,
        String eventPhase,
        Instant timestamp,
        String testId,
        String testType,
        String cluster,
        String namespace,
        String deployment,
        String podName,
        String kubeNode,
        String host,
        String eventStatus,
        Long durationMs,
        String message) {
}
