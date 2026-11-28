package com.creditsea.lending.mock.cersai;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Simulated CERSAI CKYC registry: search by PAN (+ DOB), then download the record by its
 * 14-digit CKYC number. Behaviour per PAN is described in {@link Scenario}.
 */
@RestController
public class CkycController {

    private static final Logger log = LoggerFactory.getLogger(CkycController.class);
    private static final int TRANSIENT_FAILURES = 2;

    /** The identity every "found" scenario returns; register the test customer with these values. */
    static final String CANONICAL_NAME = "RAHUL KUMAR VERMA";
    static final LocalDate CANONICAL_DOB = LocalDate.of(1990, 5, 15);

    private final byte[] apiKey;
    private final Duration timeoutDelay;
    private final Map<String, AtomicInteger> transientCalls = new ConcurrentHashMap<>();
    private final Map<String, String> panByCkycNumber = new ConcurrentHashMap<>();

    public CkycController(@Value("${mock.cersai.api-key}") String apiKey,
                          @Value("${mock.cersai.timeout-scenario-delay:10s}") Duration timeoutDelay) {
        this.apiKey = apiKey.getBytes(StandardCharsets.UTF_8);
        this.timeoutDelay = timeoutDelay;
    }

    @PostMapping("/cersai/v1/search")
    public ResponseEntity<Map<String, Object>> search(@RequestHeader(value = "X-Api-Key", required = false) String key,
                                                      @Valid @RequestBody SearchRequest request) throws InterruptedException {
        if (!authorised(key)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "INVALID_API_KEY"));
        }
        String pan = request.pan().trim().toUpperCase();
        Scenario scenario = Scenario.forPan(pan);
        log.info("CKYC search scenario={}", scenario);
        switch (scenario) {
            case TIMEOUT -> {
                Thread.sleep(timeoutDelay.toMillis());
                return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT).body(Map.of("error", "UPSTREAM_TIMEOUT"));
            }
            case ERROR -> {
                return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", "REGISTRY_INTERNAL_ERROR"));
            }
            case TRANSIENT_THEN_FOUND -> {
                if (transientCalls.computeIfAbsent(pan, p -> new AtomicInteger()).incrementAndGet() <= TRANSIENT_FAILURES) {
                    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", "REGISTRY_BUSY"));
                }
            }
            case NOT_FOUND -> {
                return ResponseEntity.ok(Map.of("status", "NOT_FOUND"));
            }
            default -> {
                // found variants below
            }
        }
        String ckycNumber = ckycNumber(pan);
        panByCkycNumber.put(ckycNumber, pan);
        return ResponseEntity.ok(Map.of("status", "FOUND", "ckycNumber", ckycNumber, "kycDate", "2019-08-21"));
    }

    @PostMapping("/cersai/v1/download")
    public ResponseEntity<Map<String, Object>> download(@RequestHeader(value = "X-Api-Key", required = false) String key,
                                                        @Valid @RequestBody DownloadRequest request) {
        if (!authorised(key)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "INVALID_API_KEY"));
        }
        Optional<String> pan = Optional.ofNullable(panByCkycNumber.get(request.ckycNumber()));
        if (pan.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "CKYC_RECORD_NOT_FOUND"));
        }
        Scenario scenario = Scenario.forPan(pan.get());
        String name = scenario == Scenario.NAME_MISMATCH ? "SURESH IYER" : CANONICAL_NAME;
        LocalDate dob = scenario == Scenario.DOB_MISMATCH ? LocalDate.of(1985, 1, 1) : CANONICAL_DOB;

        Map<String, Object> record = new LinkedHashMap<>();
        record.put("ckycNumber", request.ckycNumber());
        record.put("fullName", name);
        record.put("dateOfBirth", dob.toString());
        record.put("gender", "M");
        record.put("photoReference", "cersai://photos/" + request.ckycNumber() + ".jpg");
        record.put("addresses", List.of(
                Map.of("type", "PERMANENT", "line1", "Flat 402, Lotus Residency", "line2", "Andheri East",
                        "city", "Mumbai", "district", "Mumbai Suburban", "state", "Maharashtra", "pincode", "400069"),
                Map.of("type", "CORRESPONDENCE", "line1", "12 MG Road", "line2", "Ashok Nagar",
                        "city", "Bengaluru", "district", "Bengaluru Urban", "state", "Karnataka", "pincode", "560001")));
        return ResponseEntity.ok(record);
    }

    /** Test helper: forget transient-failure counters. */
    @PostMapping("/cersai/v1/_reset")
    public Map<String, String> reset() {
        transientCalls.clear();
        return Map.of("status", "RESET");
    }

    private boolean authorised(String key) {
        return key != null && MessageDigest.isEqual(apiKey, key.getBytes(StandardCharsets.UTF_8));
    }

    /** Deterministic 14-digit CKYC number for a PAN. */
    static String ckycNumber(String pan) {
        long value = Math.abs((long) pan.hashCode() * 7919L) % 10_000_000_000_000L;
        return "5" + String.format("%013d", value);
    }

    record SearchRequest(@NotBlank String pan, String dateOfBirth) {
    }

    record DownloadRequest(@NotBlank String ckycNumber, String dateOfBirth) {
    }
}
