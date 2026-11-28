package com.creditsea.lending.kyc.application.workflow.ckyc;

import com.creditsea.lending.kyc.application.workflow.ExchangeRecorder;
import com.creditsea.lending.kyc.application.workflow.KycJob;
import com.creditsea.lending.kyc.application.workflow.ResilientProviderCaller;
import com.creditsea.lending.kyc.application.workflow.StepTracker;
import com.creditsea.lending.kyc.application.workflow.WorkflowOutcome;
import com.creditsea.lending.kyc.domain.KycDecision;
import com.creditsea.lending.kyc.infrastructure.provider.CersaiClient;
import com.creditsea.lending.kyc.infrastructure.provider.ProviderException;
import com.creditsea.lending.kyc.infrastructure.provider.ProviderException.Kind;
import com.creditsea.lending.kyc.infrastructure.provider.ProviderResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The CKYC decision logic against every registry behaviour, with retries and the audit trail. */
class CkycWorkflowTest {

    static final LocalDate DOB = LocalDate.of(1990, 5, 15);
    static final String PAN = "ABCPV1234K";

    final JsonMapper json = JsonMapper.builder().build();
    CersaiClient cersai;
    StepTracker steps;
    ExchangeRecorder exchanges;
    CkycWorkflow workflow;
    String providerCode;

    @BeforeEach
    void setUp() {
        cersai = mock(CersaiClient.class);
        steps = mock(StepTracker.class);
        exchanges = mock(ExchangeRecorder.class);
        workflow = new CkycWorkflow(cersai, new ResilientProviderCaller(), json);
        providerCode = "TEST_" + System.nanoTime();   // fresh circuit breaker per test
    }

    @Test
    void verifiesWhenNameAndDobMatchAndCarriesTheKycAddress() {
        found("RAHUL KUMAR VERMA", DOB);

        WorkflowOutcome outcome = workflow.run(job("Rahul K Verma"));

        assertThat(outcome.decision()).isEqualTo(KycDecision.VERIFIED);
        assertThat(outcome.reason()).isEqualTo("CKYC_VERIFIED");
        assertThat(outcome.referenceNumber()).isEqualTo("50000000001234");
        assertThat(outcome.kycAddress().pincode()).isEqualTo("400069");
        assertThat(outcome.addressSource()).isEqualTo("CKYC");
        assertThat(outcome.matches()).extracting(WorkflowOutcome.Match::attribute).containsExactly("NAME", "DOB", "GENDER");
        assertThat(outcome.documents()).singleElement().satisfies(d -> assertThat(d.docType()).isEqualTo("PHOTO"));
        verify(steps).succeed("DECIDE");
    }

    @Test
    void rejectsWhenTheRegistryHasNoRecord() {
        when(cersai.search(PAN, DOB)).thenReturn(response("{\"status\":\"NOT_FOUND\"}"));

        WorkflowOutcome outcome = workflow.run(job("Rahul Kumar Verma"));

        assertThat(outcome.decision()).isEqualTo(KycDecision.REJECTED);
        assertThat(outcome.reason()).isEqualTo("CKYC_NOT_FOUND");
        verify(cersai, never()).download(anyString(), any());
        verify(steps).skipRemaining();
    }

    @Test
    void rejectsOnNameMismatchAndRecordsTheScore() {
        found("SURESH IYER", DOB);

        WorkflowOutcome outcome = workflow.run(job("Rahul Kumar Verma"));

        assertThat(outcome.decision()).isEqualTo(KycDecision.REJECTED);
        assertThat(outcome.reason()).isEqualTo("NAME_MISMATCH");
        assertThat(outcome.kycAddress()).as("no address taken from a rejected record").isNull();
        WorkflowOutcome.Match name = outcome.matches().getFirst();
        assertThat(name.passed()).isFalse();
        assertThat(name.score()).isLessThan(name.threshold());
    }

    @Test
    void rejectsWhenDobDiffersEvenIfTheNameMatches() {
        found("RAHUL KUMAR VERMA", LocalDate.of(1985, 1, 1));

        WorkflowOutcome outcome = workflow.run(job("Rahul Kumar Verma"));

        assertThat(outcome.reason()).isEqualTo("DOB_MISMATCH");
    }

    @Test
    void retriesTransientFailuresWithBackoffThenSucceeds() {
        when(cersai.search(PAN, DOB))
                .thenThrow(new ProviderException(Kind.UNAVAILABLE, 503, "{}", 5, "busy"))
                .thenThrow(new ProviderException(Kind.UNAVAILABLE, 503, "{}", 5, "busy"))
                .thenReturn(response("{\"status\":\"FOUND\",\"ckycNumber\":\"50000000001234\"}"));
        when(cersai.download("50000000001234", DOB)).thenReturn(record("RAHUL KUMAR VERMA", DOB));

        WorkflowOutcome outcome = workflow.run(job("Rahul Kumar Verma"));

        assertThat(outcome.decision()).isEqualTo(KycDecision.VERIFIED);
        verify(cersai, times(3)).search(PAN, DOB);
        verify(exchanges, times(3)).record(any(), eq("CKYC_SEARCH"), any(Integer.class), anyString(), any(), any(), anyString(), any(Long.class), any());
        verify(steps, times(3)).attempt("SEARCH");
    }

    @Test
    void failsAfterRetriesWhenTheRegistryKeepsTimingOut() {
        when(cersai.search(PAN, DOB)).thenThrow(new ProviderException(Kind.TIMEOUT, null, null, 3000, "timeout"));

        WorkflowOutcome outcome = workflow.run(job("Rahul Kumar Verma"));

        assertThat(outcome.decision()).isEqualTo(KycDecision.FAILED);
        assertThat(outcome.reason()).isEqualTo("REGISTRY_TIMEOUT");
        verify(cersai, times(3)).search(PAN, DOB);
        verify(steps).fail(eq("SEARCH"), eq("REGISTRY_TIMEOUT"), anyString());
    }

    @Test
    void doesNotRetryARequestTheRegistryRefused() {
        when(cersai.search(PAN, DOB)).thenThrow(new ProviderException(Kind.REJECTED, 400, "{}", 5, "bad request"));

        WorkflowOutcome outcome = workflow.run(job("Rahul Kumar Verma"));

        assertThat(outcome.reason()).isEqualTo("REGISTRY_REJECTED");
        verify(cersai, times(1)).search(PAN, DOB);
    }

    @Test
    void circuitBreakerFailsFastOnceTheRegistryIsDown() {
        when(cersai.search(PAN, DOB)).thenThrow(new ProviderException(Kind.UNAVAILABLE, 500, "{}", 5, "down"));
        for (int i = 0; i < 3; i++) {   // 9 failed calls: below the minimum of 10, so the breaker stays closed
            assertThat(workflow.run(job("Rahul Kumar Verma")).reason()).isEqualTo("REGISTRY_ERROR");
        }

        // the 10th call fails and opens the breaker; the retry is then refused without calling the registry
        WorkflowOutcome outcome = workflow.run(job("Rahul Kumar Verma"));

        assertThat(outcome.reason()).isEqualTo("REGISTRY_UNAVAILABLE");
        verify(cersai, times(10)).search(PAN, DOB);
        assertThat(workflow.run(job("Rahul Kumar Verma")).reason()).isEqualTo("REGISTRY_UNAVAILABLE");
        verify(cersai, times(10)).search(PAN, DOB);
        verify(exchanges, atLeastOnce()).record(any(), eq("CKYC_SEARCH"), any(Integer.class), anyString(), any(), any(), eq("CIRCUIT_OPEN"), any(Long.class), any());
    }

    // ---------------------------------------------------------------- helpers

    private KycJob job(String customerName) {
        JsonNode params = json.readTree("""
                {"nameMatchThreshold": 0.85, "retry": {"maxAttempts": 3, "initialDelayMs": 1, "multiplier": 2.0, "jitterMs": 0},
                 "circuitBreaker": {"failureRateThreshold": 75, "slidingWindowSize": 20, "minimumNumberOfCalls": 10, "openStateSeconds": 60}}""");
        when(steps.stepId(anyString())).thenReturn("step");
        return new KycJob("request-1", providerCode, params,
                new KycJob.CustomerIdentity("customer-1", customerName, DOB, "MALE", PAN), steps, exchanges);
    }

    private void found(String name, LocalDate dob) {
        when(cersai.search(PAN, DOB)).thenReturn(response("{\"status\":\"FOUND\",\"ckycNumber\":\"50000000001234\"}"));
        when(cersai.download("50000000001234", DOB)).thenReturn(record(name, dob));
    }

    private ProviderResponse record(String name, LocalDate dob) {
        return response("""
                {"ckycNumber":"50000000001234","fullName":"%s","dateOfBirth":"%s","gender":"M",
                 "photoReference":"cersai://photos/50000000001234.jpg",
                 "addresses":[{"type":"CORRESPONDENCE","line1":"12 MG Road","city":"Bengaluru","state":"Karnataka","pincode":"560001"},
                              {"type":"PERMANENT","line1":"Flat 402, Lotus Residency","line2":"Andheri East","city":"Mumbai",
                               "district":"Mumbai Suburban","state":"Maharashtra","pincode":"400069"}]}""".formatted(name, dob));
    }

    private ProviderResponse response(String body) {
        return new ProviderResponse(200, json.readTree(body), body, 5);
    }
}
