package com.creditsea.lending.customer;

import com.creditsea.lending.commons.id.Ids;
import com.creditsea.lending.commons.security.ServiceTokenSigner;
import com.creditsea.lending.commons.testsupport.MySqlMigrationSupport;
import com.creditsea.lending.customer.infrastructure.auth.AuthServiceClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Customer Service over HTTP against MySQL 8.4. The Auth lookup of the verified mobile is mocked;
 * everything else (validation, encryption, idempotency, locking, state machine) is real.
 */
@Testcontainers
@SpringBootTest(properties = {
        "CUSTOMER_DB_USER=unused", "CUSTOMER_DB_PASSWORD=unused",
        "SVC_SECRET_CUSTOMER=" + CustomerFlowIT.CUSTOMER_SECRET,
        "SVC_SECRET_BFF=" + CustomerFlowIT.BFF_SECRET,
        "SVC_SECRET_KYC=" + CustomerFlowIT.KYC_SECRET,
        "CUSTOMER_ENC_KEY_V1=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "CUSTOMER_BLIND_INDEX_KEY=ZmVkY2JhOTg3NjU0MzIxMGZlZGNiYTk4NzY1NDMyMTA="
})
@AutoConfigureMockMvc
class CustomerFlowIT {

    static final String CUSTOMER_SECRET = "customer-secret-at-least-32-bytes!!";
    static final String BFF_SECRET = "bff-secret-at-least-32-bytes-long!!!";
    static final String KYC_SECRET = "kyc-secret-at-least-32-bytes-long!!!";

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = MySqlMigrationSupport.mysql("customer_db");

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @MockitoBean
    AuthServiceClient auth;

    final JsonMapper json = JsonMapper.builder().build();
    String userId;
    String pan;

    @BeforeEach
    void setUp() {
        userId = Ids.newId();
        pan = "ABCPV" + (1000 + ThreadLocalRandom.current().nextInt(8999)) + "K";
        when(auth.verifiedMobile(anyString())).thenReturn("9876543210");
    }

    @Test
    void registersWithEncryptedPiiAndMaskedResponse() throws Exception {
        register(userId, body(pan, "1990-05-15"), null)
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.pan").value("XXXXX" + pan.substring(5, 9) + "X"))
                .andExpect(jsonPath("$.mobile").value("XXXXXX3210"))
                .andExpect(jsonPath("$.addresses[0].type").value("CURRENT"))
                .andExpect(jsonPath("$.addresses[0].source").value("SELF_DECLARED"))
                .andExpect(content().string(not(org.hamcrest.Matchers.containsString(pan))));

        var row = jdbc.queryForMap("SELECT pan_enc, dob_enc, mobile_enc, pan_hash FROM customers WHERE user_id = ?", userId);
        assertThat(row.get("pan_enc").toString()).startsWith("v1:").doesNotContain(pan);
        assertThat(row.get("dob_enc").toString()).startsWith("v1:").doesNotContain("1990");
        assertThat(row.get("mobile_enc").toString()).doesNotContain("9876543210");
        assertThat(row.get("pan_hash").toString()).hasSize(64);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM customer_status_history h JOIN customers c ON c.id = h.customer_id WHERE c.user_id = ? AND h.to_status = 'REGISTERED' AND h.from_status IS NULL",
                Integer.class, userId)).isEqualTo(1);
    }

    @Test
    void oneCustomerPerUserAndOnePanPerCustomer() throws Exception {
        register(userId, body(pan, "1990-05-15"), null).andExpect(status().isCreated());

        register(userId, body("ABCPZ9999Z", "1990-05-15"), null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CUSTOMER_ALREADY_EXISTS"));
        register(Ids.newId(), body(pan.toLowerCase(), "1991-01-01"), null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAN_ALREADY_REGISTERED"));
    }

    @Test
    void idempotencyKeyReplaysTheFirstResponse() throws Exception {
        String first = register(userId, body(pan, "1990-05-15"), "key-1").andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "false"))
                .andReturn().getResponse().getContentAsString();

        String second = register(userId, body(pan, "1990-05-15"), "key-1").andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(second).get("customerId")).isEqualTo(json.readTree(first).get("customerId"));

        register(userId, body(pan, "1985-01-01"), "key-1").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM customers WHERE user_id = ?", Integer.class, userId)).isEqualTo(1);
    }

    @Test
    void validatesPanAgeEmailAndPincode() throws Exception {
        String invalid = """
                {"fullName":"R4hul","dateOfBirth":"2012-01-01","gender":"ROBOT","email":"not-an-email","pan":"ABC123",
                 "currentAddress":{"line1":"12 MG Road","city":"Bengaluru","state":"Karnataka","pincode":"012345"}}""";
        register(userId, invalid, null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].field").value(containsInAnyOrder(
                        "fullName", "dateOfBirth", "gender", "email", "pan", "currentAddress.pincode")));

        register(userId, body(pan, "1955-01-01"), null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("dateOfBirth"));
    }

    @Test
    void profileUpdatesNeedTheCurrentVersion() throws Exception {
        String customerId = registerAndGetId();

        mvc.perform(asBff(patch("/internal/customers/{id}", customerId)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"new@example.com\"}"))
                .andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.code").value("PRECONDITION_REQUIRED"));

        mvc.perform(asBff(patch("/internal/customers/{id}", customerId)).header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"new@example.com\",\"currentAddress\":{\"line1\":\"7 Park Street\",\"city\":\"Kolkata\",\"state\":\"West Bengal\",\"pincode\":\"700016\"}}"))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.email").value("new@example.com"))
                .andExpect(jsonPath("$.addresses.length()").value(1))
                .andExpect(jsonPath("$.addresses[0].city").value("Kolkata"));

        // a client still holding version 0 cannot overwrite the change
        mvc.perform(asBff(patch("/internal/customers/{id}", customerId)).header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"stale@example.com\"}"))
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                .andExpect(jsonPath("$.currentVersion").value(1));

        mvc.perform(asBff(get("/internal/customers/{id}/addresses?includeInactive=true", customerId)))
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void kycDrivesTheLifecycleIdempotentlyAndLocksIdentityFields() throws Exception {
        String customerId = registerAndGetId();
        String requestId = Ids.newId();
        String started = Ids.newId();

        updateStatus(customerId, statusBody("KYC_PENDING", "KYC_STARTED", requestId, started, null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("KYC_PENDING"));
        updateStatus(customerId, statusBody("KYC_PENDING", "KYC_STARTED", requestId, started, null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("KYC_PENDING"));

        String kycAddress = "{\"line1\":\"Flat 402, Lotus Residency\",\"line2\":\"Andheri East\",\"city\":\"Mumbai\",\"district\":\"Mumbai Suburban\",\"state\":\"Maharashtra\",\"pincode\":\"400069\"}";
        updateStatus(customerId, statusBody("KYC_VERIFIED", "CKYC_VERIFIED", requestId, Ids.newId(), kycAddress))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("KYC_VERIFIED"));

        mvc.perform(asBff(get("/internal/customers/{id}", customerId)))
                .andExpect(jsonPath("$.status").value("KYC_VERIFIED"))
                .andExpect(jsonPath("$.kycVerifiedAt").exists())
                .andExpect(jsonPath("$.addresses[?(@.type == 'KYC')].source").value(org.hamcrest.Matchers.contains("CKYC")))
                .andExpect(jsonPath("$.addresses[?(@.type == 'KYC')].kycRequestId").value(org.hamcrest.Matchers.contains(requestId)));

        String etag = mvc.perform(asBff(get("/internal/customers/{id}", customerId))).andReturn().getResponse().getHeader("ETag");
        mvc.perform(asBff(patch("/internal/customers/{id}", customerId)).header("If-Match", etag)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"fullName\":\"Someone Else\",\"pan\":\"ZZZPZ9999Z\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("FIELD_LOCKED"))
                .andExpect(jsonPath("$.errors[*].field").value(containsInAnyOrder("fullName", "pan")));
        mvc.perform(asBff(patch("/internal/customers/{id}", customerId)).header("If-Match", etag)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"still-editable@example.com\"}"))
                .andExpect(status().isOk());

        updateStatus(customerId, statusBody("KYC_PENDING", "KYC_STARTED", Ids.newId(), Ids.newId(), null))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));

        mvc.perform(asBff(get("/internal/customers/{id}/status-history", customerId)))
                .andExpect(jsonPath("$[*].toStatus").value(org.hamcrest.Matchers.contains("REGISTERED", "KYC_PENDING", "KYC_VERIFIED")))
                .andExpect(jsonPath("$[1].changedBy").value("service:kyc-service"))
                .andExpect(jsonPath("$[2].reason").value("CKYC_VERIFIED"));
    }

    @Test
    void piiEndpointsAreRestrictedToTheirCallers() throws Exception {
        String customerId = registerAndGetId();

        mvc.perform(get("/internal/customers/{id}/kyc-profile", customerId).header("X-Service-Token", token("kyc-service", KYC_SECRET)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pan").value(pan))
                .andExpect(jsonPath("$.dateOfBirth").value("1990-05-15"));
        mvc.perform(asBff(get("/internal/customers/{id}/kyc-profile", customerId)))
                .andExpect(status().isForbidden());
        mvc.perform(asBff(put("/internal/customers/{id}/status", customerId)).contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("KYC_PENDING", "X", null, Ids.newId(), null)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/internal/customers/{id}", customerId)).andExpect(status().isUnauthorized());
    }

    @Test
    void looksUpByUserForTheBffContext() throws Exception {
        String customerId = registerAndGetId();

        mvc.perform(asBff(get("/internal/customers/by-user/{userId}", userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(customerId))
                .andExpect(jsonPath("$.status").value("REGISTERED"));
        mvc.perform(asBff(get("/internal/customers/by-user/{userId}", Ids.newId())))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("CUSTOMER_NOT_FOUND"));
    }

    // ---------------------------------------------------------------- helpers

    private String registerAndGetId() throws Exception {
        String response = register(userId, body(pan, "1990-05-15"), null).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("customerId").asString();
    }

    private ResultActions register(String userId, String body, String idempotencyKey) throws Exception {
        MockHttpServletRequestBuilder request = asBff(post("/internal/customers")).header("X-User-Id", userId)
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        return mvc.perform(request);
    }

    private ResultActions updateStatus(String customerId, String body) throws Exception {
        return mvc.perform(put("/internal/customers/{id}/status", customerId)
                .header("X-Service-Token", token("kyc-service", KYC_SECRET))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String body(String pan, String dob) {
        return """
                {"fullName":"Rahul Kumar Verma","dateOfBirth":"%s","gender":"male","email":"Rahul@Example.com","pan":"%s",
                 "currentAddress":{"line1":"12 MG Road","city":"Bengaluru","state":"Karnataka","pincode":"560001"}}"""
                .formatted(dob, pan);
    }

    private static String statusBody(String target, String reason, String referenceId, String eventId, String kycAddress) {
        return "{\"targetStatus\":\"" + target + "\",\"reason\":\"" + reason + "\",\"eventId\":\"" + eventId + "\""
                + (referenceId == null ? "" : ",\"referenceId\":\"" + referenceId + "\"")
                + (kycAddress == null ? "" : ",\"addressSource\":\"CKYC\",\"kycAddress\":" + kycAddress) + "}";
    }

    private static MockHttpServletRequestBuilder asBff(MockHttpServletRequestBuilder request) {
        return request.header("X-Service-Token", token("bff", BFF_SECRET));
    }

    private static String token(String caller, String secret) {
        return new ServiceTokenSigner(caller, secret, Duration.ofSeconds(60), Clock.systemUTC()).sign("customer-service");
    }
}
