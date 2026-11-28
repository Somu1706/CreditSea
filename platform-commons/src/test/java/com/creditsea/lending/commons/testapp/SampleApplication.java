package com.creditsea.lending.commons.testapp;

import com.creditsea.lending.commons.error.ApiException;
import com.creditsea.lending.commons.error.CommonErrorCode;
import com.creditsea.lending.commons.security.InternalApi;
import com.creditsea.lending.commons.web.RequestIds;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** A minimal service used to test the platform auto-configuration end to end. */
@SpringBootApplication
public class SampleApplication {

    @RestController
    @InternalApi(callers = "bff")
    static class SampleInternalController {

        @GetMapping("/internal/samples/{id}")
        Map<String, String> get(@PathVariable String id) {
            return Map.of("id", id, "requestId", RequestIds.current());
        }

        @InternalApi(callers = "kyc-service")
        @GetMapping("/internal/samples/{id}/pii")
        Map<String, String> pii(@PathVariable String id) {
            return Map.of("id", id);
        }

        @PostMapping("/internal/samples")
        Map<String, String> create(@Valid @RequestBody SampleRequest request) {
            return Map.of("name", request.name());
        }

        @GetMapping("/internal/samples/{id}/conflict")
        Map<String, String> conflict(@PathVariable String id) {
            throw new ApiException(CommonErrorCode.CONFLICT, "Sample already exists.");
        }

        @GetMapping("/internal/samples/{id}/crash")
        Map<String, String> crash(@PathVariable String id) {
            throw new IllegalStateException("database password=hunter2 leaked in message");
        }
    }

    @RestController
    static class UndeclaredInternalController {

        @GetMapping("/internal/undeclared")
        Map<String, String> undeclared() {
            return Map.of("open", "true");
        }
    }

    record SampleRequest(@NotBlank String name,
                         @Pattern(regexp = "^[A-Z]{5}[0-9]{4}[A-Z]$", message = "must be a valid PAN") String pan) {
    }
}
