package com.example.loadtest_demo.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.loadtest_demo.monitoring.DomainEventLogger;
import com.example.loadtest_demo.monitoring.RuntimeIdentity;

@RestController
@RequestMapping("/")
public class LoadController {
    private static final Logger log = LoggerFactory.getLogger(LoadController.class);
    private final DomainEventLogger events;
    private final RuntimeIdentity identity;

    public LoadController(DomainEventLogger events, RuntimeIdentity identity) {
        this.events = events;
        this.identity = identity;
    }

    @GetMapping("hello")
    public String hello() {
        return "Hello World";
    }

    @GetMapping("load/test")
    public String start(@RequestParam(defaultValue = "manual") String testId,
            @RequestParam(defaultValue = "demo") String testType) {
        events.emit("loadtest_lifecycle", "start", testId, testType, "accepted", null,
                "시험을 시작했습니다.");
        log.info("시험 시작 - testId: {}, testType: {}, pod: {}",
                testId, testType, identity.podName());
        return "START: " + testId;
    }

    @GetMapping("load/heartbeat")
    public String heartbeat(@RequestParam(defaultValue = "manual") String testId,
            @RequestParam(defaultValue = "demo") String testType) {
        events.emit("loadtest_lifecycle", "heartbeat", testId, testType, "active", null,
                "시험이 진행 중입니다.");
        return "HEARTBEAT: " + testId;
    }

    @GetMapping("load/end")
    public String end(@RequestParam(defaultValue = "manual") String testId,
            @RequestParam(defaultValue = "demo") String testType) {
        events.emit("loadtest_lifecycle", "end", testId, testType, "accepted", null,
                "시험을 종료했습니다.");
        log.info("시험 종료 - testId: {}, testType: {}, pod: {}",
                testId, testType, identity.podName());
        return "END: " + testId;
    }

    @GetMapping("cpu")
    public String cpu(@RequestParam(defaultValue = "manual") String testId,
            @RequestParam(defaultValue = "demo") String testType) {
        events.emit("cpu_load", "requested", testId, testType, "accepted", null,
                "CPU 부하 요청을 시작했습니다.");

        long startedAt = System.currentTimeMillis();
        long result = 0;
        for (long i = 0; i < 500_000_000L; i++) result += i;
        long durationMs = System.currentTimeMillis() - startedAt;

        events.emit("cpu_load", "completed", testId, testType, "succeeded", durationMs,
                "CPU 부하 요청을 완료했습니다.");
        log.info("CPU 부하 완료 - {}ms, pod: {}", durationMs, identity.podName());
        return "CPU DONE: " + result;
    }
}
