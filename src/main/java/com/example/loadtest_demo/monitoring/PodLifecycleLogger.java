package com.example.loadtest_demo.monitoring;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class PodLifecycleLogger {

    private static final Logger log = LoggerFactory.getLogger(PodLifecycleLogger.class);
    private static final String POD_NAME = System.getenv().getOrDefault("HOSTNAME", "unknown");

    @PostConstruct
    public void started() {
        log.info("파드 시작 - 파드명: {}", POD_NAME);
    }

    @PreDestroy
    public void stopping() {
        log.warn("파드 종료 - 파드명: {}", POD_NAME);
    }
}
