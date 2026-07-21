package com.example.loadtest_demo.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/")
public class LoadController {

    private static final Logger log = LoggerFactory.getLogger(LoadController.class);
    private static final String POD_NAME = System.getenv().getOrDefault("HOSTNAME", "unknown");

    @GetMapping("hello")
    public String hello() {
        return "Hello World";
    }

    @PostMapping("load/start")
    public String start(@RequestParam String testId) {
        String safeTestId = validateTestId(testId);
        log.info("부하테스트 시작 - 테스트ID: {}, 파드명: {}", safeTestId, POD_NAME);
        return "START: " + safeTestId;
    }

    @PostMapping("load/end")
    public String end(@RequestParam String testId) {
        String safeTestId = validateTestId(testId);
        log.info("부하테스트 종료 - 테스트ID: {}, 파드명: {}", safeTestId, POD_NAME);
        return "END: " + safeTestId;
    }

    @GetMapping("cpu")
    public String cpu(@RequestParam(defaultValue = "unregistered") String testId) {
        String safeTestId = validateTestId(testId);
        log.info("CPU 부하테스트 요청 시작 - 테스트ID: {}, 파드명: {}", safeTestId, POD_NAME);

        long start = System.currentTimeMillis();
        long result = 0;
        for (long i = 0; i < 500_000_000L; i++) {
            result += i;
        }
        long durationMs = System.currentTimeMillis() - start;

        log.info("CPU 부하테스트 요청 종료 - 테스트ID: {}, 파드명: {}, 실행시간: {}ms",
                safeTestId, POD_NAME, durationMs);
        return "CPU TEST DONE : " + result;
    }

    private String validateTestId(String testId) {
        if (testId == null || !testId.matches("[A-Za-z0-9._-]{1,64}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid testId");
        }
        return testId;
    }
}
