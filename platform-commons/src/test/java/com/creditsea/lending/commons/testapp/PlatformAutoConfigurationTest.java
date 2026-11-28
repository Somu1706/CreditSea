package com.creditsea.lending.commons.testapp;

import com.creditsea.lending.commons.security.ServiceTokenSigner;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Duration;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasLength;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Boots a sample service with the platform auto-configuration and checks the security and
 * error-handling contract every real service inherits. Needs no database or Docker.
 */
@SpringBootTest(classes = SampleApplication.class, properties = {
        "spring.application.name=sample-service",
        "platform.service-auth.service-name=sample-service",
        "platform.service-auth.secret=sample-secret-that-is-at-least-32-bytes",
        "platform.service-auth.trusted-callers.bff=" + PlatformAutoConfigurationTest.BFF_SECRET,
        "platform.service-auth.trusted-callers.kyc-service=" + PlatformAutoConfigurationTest.KYC_SECRET,
        "platform.service-auth.trusted-callers.evaluator=" + PlatformAutoConfigurationTest.EVALUATOR_SECRET,
        "platform.service-auth.superusers=evaluator"
})
@AutoConfigureMockMvc
class PlatformAutoConfigurationTest {

    static final String BFF_SECRET = "bff-secret-that-is-at-least-32-bytes!";
    static final String KYC_SECRET = "kyc-secret-that-is-at-least-32-bytes!";
    static final String EVALUATOR_SECRET = "evaluator-secret-at-least-32-bytes!!";

    @Autowired
    MockMvc mvc;

    private static String tokenFrom(String caller, String secret) {
        return new ServiceTokenSigner(caller, secret, Duration.ofSeconds(60), Clock.systemUTC()).sign("sample-service");
    }

    @Test
    void rejectsInternalCallWithoutServiceToken() throws Exception {
        mvc.perform(get("/internal/samples/1"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED_SERVICE"))
                .andExpect(header().exists("X-Request-Id"));
    }

    @Test
    void rejectsForgedServiceToken() throws Exception {
        mvc.perform(get("/internal/samples/1").header("X-Service-Token", tokenFrom("bff", KYC_SECRET)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED_SERVICE"));
    }

    @Test
    void allowsDeclaredCallerAndPropagatesRequestId() throws Exception {
        mvc.perform(get("/internal/samples/42")
                        .header("X-Service-Token", tokenFrom("bff", BFF_SECRET))
                        .header("X-Request-Id", "req-from-bff-0001"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-Id", "req-from-bff-0001"))
                .andExpect(jsonPath("$.id").value("42"))
                .andExpect(jsonPath("$.requestId").value("req-from-bff-0001"));
    }

    @Test
    void replacesMalformedRequestIdInsteadOfTrustingIt() throws Exception {
        mvc.perform(get("/internal/samples/42")
                        .header("X-Service-Token", tokenFrom("bff", BFF_SECRET))
                        .header("X-Request-Id", "bad id\r\ninjected"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-Id", hasLength(36)))
                .andExpect(header().string("X-Request-Id", not(containsString("injected"))));
    }

    @Test
    void methodLevelDeclarationNarrowsAllowedCallers() throws Exception {
        mvc.perform(get("/internal/samples/42/pii").header("X-Service-Token", tokenFrom("bff", BFF_SECRET)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN_CALLER"));
        mvc.perform(get("/internal/samples/42/pii").header("X-Service-Token", tokenFrom("kyc-service", KYC_SECRET)))
                .andExpect(status().isOk());
    }

    @Test
    void superuserMayCallAnyInternalEndpoint() throws Exception {
        mvc.perform(get("/internal/samples/42/pii").header("X-Service-Token", tokenFrom("evaluator", EVALUATOR_SECRET)))
                .andExpect(status().isOk());
    }

    @Test
    void internalEndpointWithoutDeclarationIsDeniedByDefault() throws Exception {
        mvc.perform(get("/internal/undeclared").header("X-Service-Token", tokenFrom("bff", BFF_SECRET)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN_CALLER"));
    }

    @Test
    void pathsOutsideTheInternalApiAreClosed() throws Exception {
        mvc.perform(get("/anything-else")).andExpect(status().isUnauthorized());
    }

    @Test
    void validationErrorsListFieldsWithoutEchoingValues() throws Exception {
        mvc.perform(post("/internal/samples")
                        .header("X-Service-Token", tokenFrom("bff", BFF_SECRET))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"pan\":\"SECRETVALUE\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.length()").value(2))
                .andExpect(content().string(not(containsString("SECRETVALUE"))));
    }

    @Test
    void malformedJsonIsA400WithStableCode() throws Exception {
        mvc.perform(post("/internal/samples")
                        .header("X-Service-Token", tokenFrom("bff", BFF_SECRET))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void businessExceptionsCarryTheirCode() throws Exception {
        mvc.perform(get("/internal/samples/1/conflict").header("X-Service-Token", tokenFrom("bff", BFF_SECRET)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"))
                .andExpect(jsonPath("$.detail").value("Sample already exists."))
                .andExpect(jsonPath("$.requestId").exists());
    }

    @Test
    void unexpectedErrorsNeverLeakInternals() throws Exception {
        mvc.perform(get("/internal/samples/1/crash").header("X-Service-Token", tokenFrom("bff", BFF_SECRET)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(content().string(not(containsString("hunter2"))))
                .andExpect(content().string(not(containsString("IllegalStateException"))));
    }
}
