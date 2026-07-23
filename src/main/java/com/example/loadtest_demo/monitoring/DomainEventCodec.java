package com.example.loadtest_demo.monitoring;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
public class DomainEventCodec {
    private final ObjectMapper objectMapper;

    public DomainEventCodec(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String serialize(DomainEvent event) {
        validate(event);
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("Unable to serialize domain event", exception);
        }
    }

    public String prettyPrint(DomainEvent event) {
        validate(event);
        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(event);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("Unable to pretty print domain event", exception);
        }
    }

    public DomainEvent parse(String json) {
        try {
            DomainEvent event = objectMapper.readValue(json, DomainEvent.class);
            validate(event);
            return event;
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("Invalid domain event JSON: " + exception.getOriginalMessage(), exception);
        }
    }

    private void validate(DomainEvent event) {
        List<String> violations = new ArrayList<>();
        required(event.schemaVersion(), "schema_version", violations);
        required(event.eventType(), "event_type", violations);
        required(event.eventPhase(), "event_phase", violations);
        if (event.timestamp() == null) violations.add("timestamp is required");
        required(event.testId(), "test_id", violations);
        required(event.testType(), "test_type", violations);
        required(event.cluster(), "cluster", violations);
        required(event.namespace(), "namespace", violations);
        required(event.deployment(), "deployment", violations);
        if (!violations.isEmpty()) throw new IllegalArgumentException(String.join(", ", violations));
    }

    private void required(String value, String field, List<String> violations) {
        if (value == null || value.isBlank()) violations.add(field + " is required");
    }
}
