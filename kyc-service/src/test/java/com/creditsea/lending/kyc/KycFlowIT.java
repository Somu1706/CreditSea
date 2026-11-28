package com.creditsea.lending.kyc;

import com.creditsea.lending.commons.id.Ids;
import com.creditsea.lending.commons.security.ServiceTokenSigner;
import com.creditsea.lending.commons.testsupport.MySqlMigrationSupport;
import com.creditsea.lending.kyc.application.workflow.KycJob.CustomerIdentity;
import com.creditsea.lending.kyc.infrastructure.customer.CustomerServiceClient;
import com.creditsea.lending.kyc.infrastructure.customer.CustomerServiceClient.Delivery;
import com.creditsea.lending.kyc.infrastructure.customer.CustomerServiceClient.StatusChange;
import com.creditsea.lending.kyc.infrastructure.provider.CersaiClient;
import com.creditsea.lending.kyc.infrastructure.provider.ProviderException;
import com.creditsea.lending.kyc.infrastructure.provider.ProviderResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The asynchronous KYC flow on MySQL: initiate returns 202 at once, the worker runs CKYC, the
 * decision and its outbox event commit together, and the relay delivers status changes to
 * Customer Service in order. Registry and Customer Service are replaced by scripted fakes.
 */
@Testcontainers
@SpringBootTest(properties = {
        "KYC_DB_USER=unused", "KYC_DB_PASSWORD=unused",
        "SVC_SECRET_KYC=" + KycFlowIT.KYC_SECRET,
        "SVC_SECRET_BFF=" + KycFlowIT.BFF_SECRET,
        "KYC_ENC_KEY_V1=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "KYC_BLIND_INDEX_KEY=ZmVkY2JhOTg3NjU0MzIxMGZlZGNiYTk4NzY1NDMyMTA=",
        "CERSAI_API_KEY=test",
        "kyc.worker.poll-interval=300ms",
        "kyc.outbox.poll-interval=300ms"
})
@AutoConfigureMockMvc
class KycFlowIT {

    static final String KYC_SECRET = "kyc-secret-at-least-32-bytes-long!!!";
    static final String BFF_SECRET = "bff-secret-at-least-32-bytes-long!!!";
    static final LocalDate DOB = LocalDate.of(1990, 5, 15);

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = MySqlMigrationSupport.mysql("kyc_db");

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @MockitoBean
    CersaiClient cersai;
    @MockitoBean
    CustomerServiceClient customers;

    final JsonMapper json = JsonMapper.builder().build();
    final List<Map.Entry<String, StatusChange>> delivered = new CopyOnWriteArrayList<>();
    final Map<String, AtomicInteger> refusalsLeft = new ConcurrentHashMap<>();

    @BeforeEach
    void fakes() {
        when(customers.identity(anyString())).thenAnswer(inv -> {
            String customerId = inv.getArgument(0);
            return Optional.of(new CustomerIdentity(customerId, "Rahul Kumar Verma", DOB, "MALE", panOf(customerId)));
        });
        when(customers.updateStatus(anyString(), any())).thenAnswer(inv -> {
            String customerId = inv.getArgument(0);
            AtomicInteger left = refusalsLeft.get(customerId);
            if (left != null && left.getAndDecrement() > 0) {
                return Delivery.RETRY;
            }
            delivered.add(Map.entry(customerId, inv.getArgument(1)));
            return Delivery.DELIVERED;
        });
        when(cersai.search(anyString(), any())).thenAnswer(inv -> {
            String pan = inv.getArgument(0);
            if (pan.startsWith("SLOW")) {
                Thread.sleep(2_000);
            }
            if (pan.startsWith("TIME")) {
                throw new ProviderException(ProviderException.Kind.TIMEOUT, null, null, 3000, "timeout");
            }
            return response("{\"status\":\"FOUND\",\"ckycNumber\":\"50000000001234\"}");
        });
        when(cersai.download(anyString(), any())).thenReturn(response("""
                {"ckycNumber":"50000000001234","fullName":"RAHUL KUMAR VERMA","dateOfBirth":"1990-05-15","gender":"M",
                 "photoReference":"cersai://photos/50000000001234.jpg",
                 "addresses":[{"type":"PERMANENT","line1":"Flat 402, Lotus Residency","line2":"Andheri East",
                               "city":"Mumbai","district":"Mumbai Suburban","state":"Maharashtra","pincode":"400069"}]}"""));
    }

    @Test
    void initiateReturnsAtOnceAndTheWorkerVerifiesAndNotifiesInOrder() throws Exception {
        String customerId = customer("ABCPV");

        initiate(customerId).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.attemptNo").value(1))
                .andExpect(jsonPath("$.kycRequestId").isNotEmpty());

        JsonNode latest = pollLatest(customerId, view -> view.path("latest").path("customerNotified").asBoolean());
        assertThat(latest.path("effectiveStatus").asString()).isEqualTo("VERIFIED");
        assertThat(latest.at("/latest/status").asString()).isEqualTo("VERIFIED");
        assertThat(latest.at("/latest/decisionReason").asString()).isEqualTo("CKYC_VERIFIED");
        assertThat(latest.at("/latest/referenceNumber").asString()).isEqualTo("XXXXXXXXXX1234");
        assertThat(latest.at("/latest/steps")).extracting(s -> s.path("status").asString())
                .containsExactly("SUCCEEDED", "SUCCEEDED", "SUCCEEDED", "SUCCEEDED");
        assertThat(latest.at("/latest/matchScores")).anySatisfy(match -> {
            assertThat(match.path("attribute").asString()).isEqualTo("NAME");
            assertThat(match.path("passed").asBoolean()).isTrue();
        });

        List<StatusChange> changes = changesFor(customerId);
        assertThat(changes).extracting(StatusChange::targetStatus).containsExactly("KYC_PENDING", "KYC_VERIFIED");
        assertThat(changes.get(1).kycAddress().pincode()).isEqualTo("400069");
        assertThat(changes.get(1).addressSource()).isEqualTo("CKYC");
        assertThat(changes.get(0).eventId()).isNotEqualTo(changes.get(1).eventId());

        // the audit trail keeps every registry exchange, encrypted
        List<Map<String, Object>> exchanges = jdbc.queryForList(
                "SELECT e.request_enc, e.response_enc, e.masked_summary FROM kyc_provider_exchanges e JOIN kyc_requests r ON r.id = e.request_id WHERE r.customer_id = ?",
                customerId);
        assertThat(exchanges).hasSize(2);
        assertThat(exchanges).allSatisfy(row -> {
            assertThat(row.get("request_enc").toString()).startsWith("v1:").doesNotContain(panOf(customerId));
            assertThat(row.get("response_enc").toString()).doesNotContain("RAHUL");
            assertThat(row.get("masked_summary").toString()).doesNotContain(panOf(customerId));
        });

        // a verified customer cannot start again
        initiate(customerId).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("KYC_ALREADY_VERIFIED"));
    }

    @Test
    void onlyOneAttemptRunsAtATimePerCustomer() throws Exception {
        String customerId = customer("SLOWV");
        String first = json.readTree(initiate(customerId).andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString()).get("kycRequestId").asString();

        initiate(customerId).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("KYC_IN_PROGRESS"))
                .andExpect(jsonPath("$.kycRequestId").value(first));
        pollLatest(customerId, view -> view.at("/latest/status").asString().equals("VERIFIED"));
    }

    @Test
    void registryOutageEndsInFailedAndReturnsTheCustomerToRegistered() throws Exception {
        String customerId = customer("TIMEV");
        initiate(customerId).andExpect(status().isAccepted());

        JsonNode latest = pollLatest(customerId, view -> view.path("latest").path("customerNotified").asBoolean());

        assertThat(latest.at("/latest/status").asString()).isEqualTo("FAILED");
        assertThat(latest.at("/latest/decisionReason").asString()).isEqualTo("REGISTRY_TIMEOUT");
        assertThat(latest.path("effectiveStatus").isMissingNode()).as("a technical failure decides nothing").isTrue();
        assertThat(latest.at("/latest/steps/0/attempts").asInt()).isEqualTo(3);
        assertThat(latest.at("/latest/steps/0/errorCode").asString()).isEqualTo("REGISTRY_TIMEOUT");
        assertThat(latest.at("/latest/steps/1/status").asString()).isEqualTo("SKIPPED");
        List<StatusChange> changes = changesFor(customerId);
        assertThat(changes.getLast().targetStatus()).isEqualTo("REGISTERED");
        assertThat(changes.getLast().reason()).isEqualTo("KYC_TECHNICAL_FAILURE:REGISTRY_TIMEOUT");

        // and may try again: attempt 2
        initiate(customerId).andExpect(status().isAccepted()).andExpect(jsonPath("$.attemptNo").value(2));
    }

    @Test
    void outboxKeepsRetryingUntilCustomerServiceAccepts() throws Exception {
        String customerId = customer("ABCPR");
        refusalsLeft.put(customerId, new AtomicInteger(2));   // Customer Service "down" for two deliveries

        initiate(customerId).andExpect(status().isAccepted());
        pollLatest(customerId, view -> view.path("latest").path("customerNotified").asBoolean());

        assertThat(changesFor(customerId)).extracting(StatusChange::targetStatus).containsExactly("KYC_PENDING", "KYC_VERIFIED");
        assertThat(jdbc.queryForList("SELECT status FROM outbox_events WHERE aggregate_id = ?", String.class, customerId))
                .containsOnly("PUBLISHED");
        assertThat(jdbc.queryForObject("SELECT MAX(attempts) FROM outbox_events WHERE aggregate_id = ?", Integer.class, customerId))
                .isEqualTo(2);
    }

    @Test
    void rejectsUnknownOrDisabledTypesAndWrongCallers() throws Exception {
        String customerId = customer("ABCPX");
        mvc.perform(post("/internal/kyc/okyc/initiate").header("X-Service-Token", token("bff", BFF_SECRET))
                        .header("X-Customer-Id", customerId))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("KYC_TYPE_NOT_SUPPORTED"));
        mvc.perform(post("/internal/kyc/ckyc/initiate").header("X-Customer-Id", customerId))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/internal/kyc/customers/{id}/latest", customerId).header("X-Service-Token", token("bff", BFF_SECRET)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("KYC_NOT_FOUND"));
    }

    // ---------------------------------------------------------------- helpers

    private final Map<String, String> pans = new ConcurrentHashMap<>();

    private String customer(String panPrefix) {
        String customerId = Ids.newId();
        pans.put(customerId, panPrefix + String.format("%04d", Math.abs(customerId.hashCode()) % 10_000) + "K");
        return customerId;
    }

    private String panOf(String customerId) {
        return pans.getOrDefault(customerId, "ABCPV1234K");
    }

    private ResultActions initiate(String customerId) throws Exception {
        return mvc.perform(post("/internal/kyc/ckyc/initiate").header("X-Service-Token", token("bff", BFF_SECRET))
                .header("X-Customer-Id", customerId));
    }

    private JsonNode pollLatest(String customerId, Predicate<JsonNode> until) throws Exception {
        long deadline = System.currentTimeMillis() + 20_000;
        JsonNode view = null;
        while (System.currentTimeMillis() < deadline) {
            var response = mvc.perform(get("/internal/kyc/customers/{id}/latest", customerId)
                    .header("X-Service-Token", token("bff", BFF_SECRET))).andReturn().getResponse();
            if (response.getStatus() == 200) {
                view = json.readTree(response.getContentAsString());
                if (until.test(view)) {
                    return view;
                }
            }
            Thread.sleep(200);
        }
        throw new AssertionError("Condition not reached in time; last view: " + view);
    }

    private List<StatusChange> changesFor(String customerId) {
        return delivered.stream().filter(e -> e.getKey().equals(customerId)).map(Map.Entry::getValue).toList();
    }

    private ProviderResponse response(String body) {
        return new ProviderResponse(200, json.readTree(body), body, 5);
    }

    private static String token(String caller, String secret) {
        return new ServiceTokenSigner(caller, secret, Duration.ofSeconds(60), Clock.systemUTC()).sign("kyc-service");
    }
}
