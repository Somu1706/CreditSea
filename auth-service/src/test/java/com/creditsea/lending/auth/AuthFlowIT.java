package com.creditsea.lending.auth;

import com.creditsea.lending.auth.infrastructure.sms.SmsGateway;
import com.creditsea.lending.commons.security.ServiceTokenSigner;
import com.creditsea.lending.commons.testsupport.MySqlMigrationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The Auth Service end to end over HTTP, against MySQL 8.4 and Redis 7 in containers, with the
 * SMS provider replaced by a recorder so the test can read the OTP that would have been texted.
 */
@Testcontainers
@SpringBootTest(properties = {
        "AUTH_DB_USER=unused", "AUTH_DB_PASSWORD=unused", "AUTH_REDIS_PASSWORD=",
        "spring.data.redis.username=",
        "SVC_SECRET_AUTH=" + AuthFlowIT.AUTH_SECRET,
        "SVC_SECRET_BFF=" + AuthFlowIT.BFF_SECRET,
        "SVC_SECRET_CUSTOMER=" + AuthFlowIT.CUSTOMER_SECRET,
        "AUTH_ENC_KEY_V1=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "AUTH_BLIND_INDEX_KEY=ZmVkY2JhOTg3NjU0MzIxMGZlZGNiYTk4NzY1NDMyMTA=",
        "AUTH_OTP_PEPPER=cGVwcGVyLXBlcHBlci1wZXBwZXItcGVwcGVyLTMyYnk=",
        "SMS_API_KEY=test"
})
@AutoConfigureMockMvc
class AuthFlowIT {

    static final String AUTH_SECRET = "auth-secret-at-least-32-bytes-long!!";
    static final String BFF_SECRET = "bff-secret-at-least-32-bytes-long!!!";
    static final String CUSTOMER_SECRET = "customer-secret-at-least-32-bytes!!";

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = MySqlMigrationSupport.mysql("auth_db");

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @Autowired
    MockMvc mvc;
    @Autowired
    RecordingSms sms;
    @Autowired
    StringRedisTemplate redis;
    @Autowired
    JdbcTemplate jdbc;

    final JsonMapper json = JsonMapper.builder().build();
    String mobile;

    @TestConfiguration
    static class SmsStub {
        @Bean
        @Primary
        RecordingSms recordingSms() {
            return new RecordingSms();
        }
    }

    /** Captures messages instead of sending them; the test reads OTPs from here. */
    static class RecordingSms implements SmsGateway {
        final Map<String, String> lastMessage = new ConcurrentHashMap<>();

        @Override
        public String send(String mobile, String message, String reference) {
            lastMessage.put(mobile, message);
            return "msg-" + reference;
        }

        String otpFor(String mobile) {
            Matcher m = Pattern.compile("(\\d{6})").matcher(lastMessage.get(mobile));
            assertThat(m.find()).isTrue();
            return m.group(1);
        }
    }

    @BeforeEach
    void freshMobile() {
        mobile = "9" + (100_000_000 + ThreadLocalRandom.current().nextInt(899_999_999));
    }

    // ---------------------------------------------------------------- happy path

    @Test
    void signsInWithMobileOtpAndManagesTheSession() throws Exception {
        JsonNode challenge = initiate(mobile).andExpect(status().isOk())
                .andExpect(jsonPath("$.destination").value("XXXXXX" + mobile.substring(6)))
                .andExpect(jsonPath("$.expiresInSeconds").value(300))
                .andExpect(jsonPath("$.resendAfterSeconds").value(30))
                .andReturnJson();

        JsonNode tokens = verify(mobile, challenge.get("challengeId").asString(), sms.otpFor(mobile))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(jsonPath("$.refreshExpiresIn").value(2_592_000))
                .andExpect(jsonPath("$.newUser").value(true))
                .andReturnJson();
        String userId = tokens.get("userId").asString();

        // the access token is accepted, and Customer Service can read the verified mobile
        introspect(tokens.get("accessToken").asString()).andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.userId").value(userId))
                .andExpect(jsonPath("$.authType").value("MOBILE_OTP"));
        mvc.perform(get("/internal/auth/users/{id}/identities", userId).header("X-Service-Token", token("customer-service", CUSTOMER_SECRET)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].identityType").value("MOBILE"))
                .andExpect(jsonPath("$[0].value").value(mobile));

        // the OTP is stored only as a hash
        assertThat(jdbc.queryForList("SELECT secret_hash FROM auth_challenges", String.class))
                .noneMatch(hash -> hash.contains(sms.otpFor(mobile)));

        // refresh rotates the token ...
        String firstRefresh = tokens.get("refreshToken").asString();
        JsonNode rotated = refresh(firstRefresh).andExpect(status().isOk()).andReturnJson();
        assertThat(rotated.get("refreshToken").asString()).isNotEqualTo(firstRefresh);

        // ... and replaying the old one revokes the whole session
        refresh(firstRefresh).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("REFRESH_TOKEN_REUSED"));
        introspect(rotated.get("accessToken").asString()).andExpect(jsonPath("$.active").value(false));
        refresh(rotated.get("refreshToken").asString()).andExpect(status().isUnauthorized());

        // signing in again with the same mobile is the same user
        redis.delete("auth:otp:cooldown:MOBILE_OTP:" + identityHash());
        JsonNode again = initiate(mobile).andReturnJson();
        verify(mobile, again.get("challengeId").asString(), sms.otpFor(mobile))
                .andExpect(jsonPath("$.userId").value(userId))
                .andExpect(jsonPath("$.newUser").value(false));
    }

    @Test
    void supportsSeveralSessionsAndLogsOutOnlyTheCurrentOne() throws Exception {
        JsonNode phone = login(mobile);
        redis.delete("auth:otp:cooldown:MOBILE_OTP:" + identityHash());
        JsonNode laptop = login(mobile);

        mvc.perform(post("/internal/auth/logout").header("X-Service-Token", token("bff", BFF_SECRET))
                        .header("X-User-Id", phone.get("userId").asString())
                        .header("X-Session-Id", phone.get("sessionId").asString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionsRevoked").value(1));

        introspect(phone.get("accessToken").asString()).andExpect(jsonPath("$.active").value(false));
        introspect(laptop.get("accessToken").asString()).andExpect(jsonPath("$.active").value(true));
        refresh(phone.get("refreshToken").asString()).andExpect(jsonPath("$.code").value("REFRESH_TOKEN_INVALID"));
    }

    // ---------------------------------------------------------------- OTP rules

    @Test
    void wrongOtpThreeTimesLocksTheOtp() throws Exception {
        String challengeId = initiate(mobile).andReturnJson().get("challengeId").asString();
        String wrong = sms.otpFor(mobile).equals("000000") ? "111111" : "000000";

        verify(mobile, challengeId, wrong).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("OTP_INVALID")).andExpect(jsonPath("$.remainingAttempts").value(2));
        verify(mobile, challengeId, wrong).andExpect(jsonPath("$.remainingAttempts").value(1));
        verify(mobile, challengeId, wrong).andExpect(status().isLocked())
                .andExpect(jsonPath("$.code").value("OTP_ATTEMPTS_EXHAUSTED"));
        // even the right code no longer works
        verify(mobile, challengeId, sms.otpFor(mobile)).andExpect(status().isLocked());

        assertThat(jdbc.queryForList("SELECT event_type FROM auth_audit_events WHERE identity_hash = ? ORDER BY id",
                String.class, identityHash()))
                .containsSubsequence("OTP_SENT", "OTP_VERIFY_FAILED", "OTP_VERIFY_FAILED", "OTP_ATTEMPTS_EXHAUSTED");
    }

    @Test
    void repeatedlyExhaustedOtpsLockTheAccount() throws Exception {
        exhaustOneOtp();
        redis.delete("auth:otp:cooldown:MOBILE_OTP:" + identityHash());
        String challengeId = initiate(mobile).andReturnJson().get("challengeId").asString();
        String wrong = sms.otpFor(mobile).equals("000000") ? "111111" : "000000";
        verify(mobile, challengeId, wrong);
        verify(mobile, challengeId, wrong);
        verify(mobile, challengeId, wrong).andExpect(status().isLocked())
                .andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"))
                .andExpect(jsonPath("$.retryAfterSeconds").value(1800));

        redis.delete("auth:otp:cooldown:MOBILE_OTP:" + identityHash());
        initiate(mobile).andExpect(status().isLocked()).andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));
    }

    @Test
    void resendIsRefusedDuringTheCooldown() throws Exception {
        initiate(mobile).andExpect(status().isOk());

        initiate(mobile).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("OTP_COOLDOWN"))
                .andExpect(jsonPath("$.retryAfterSeconds").isNumber());
    }

    @Test
    void anExpiredOtpIsRejected() throws Exception {
        String challengeId = initiate(mobile).andReturnJson().get("challengeId").asString();
        jdbc.update("UPDATE auth_challenges SET expires_at = NOW(3) - INTERVAL 1 SECOND WHERE id = ?", challengeId);

        verify(mobile, challengeId, sms.otpFor(mobile)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("OTP_EXPIRED"));
    }

    @Test
    void aNewOtpInvalidatesThePreviousOne() throws Exception {
        String first = initiate(mobile).andReturnJson().get("challengeId").asString();
        String firstOtp = sms.otpFor(mobile);
        redis.delete("auth:otp:cooldown:MOBILE_OTP:" + identityHash());
        initiate(mobile).andExpect(status().isOk());

        verify(mobile, first, firstOtp).andExpect(jsonPath("$.code").value("OTP_NOT_ACTIVE"));
    }

    @Test
    void rejectsInvalidInputAndUnknownMethods() throws Exception {
        initiate("12345").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("mobile"));
        mvc.perform(post("/internal/auth/initiate").header("X-Service-Token", token("bff", BFF_SECRET))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"authType\":\"FACE_ID\",\"mobile\":\"" + mobile + "\"}"))
                .andExpect(jsonPath("$.code").value("AUTH_METHOD_NOT_SUPPORTED"));
    }

    // ---------------------------------------------------------------- internal API protection

    @Test
    void internalApisRequireTheRightCaller() throws Exception {
        mvc.perform(post("/internal/auth/initiate").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/internal/auth/initiate").header("X-Service-Token", token("customer-service", CUSTOMER_SECRET))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN_CALLER"));
        mvc.perform(get("/internal/auth/users/x/identities").header("X-Service-Token", token("bff", BFF_SECRET)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/.well-known/jwks.json")).andExpect(status().isOk())
                .andExpect(jsonPath("$.keys[0].kty").value("RSA"))
                .andExpect(jsonPath("$.keys[0].d").doesNotExist());
        // Internal clients attach a service token to every call, public paths included.
        mvc.perform(get("/.well-known/jwks.json").header("X-Service-Token", token("bff", BFF_SECRET)))
                .andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- helpers

    private void exhaustOneOtp() throws Exception {
        String challengeId = initiate(mobile).andReturnJson().get("challengeId").asString();
        String wrong = sms.otpFor(mobile).equals("000000") ? "111111" : "000000";
        for (int i = 0; i < 3; i++) {
            verify(mobile, challengeId, wrong);
        }
    }

    private JsonNode login(String mobile) throws Exception {
        String challengeId = initiate(mobile).andReturnJson().get("challengeId").asString();
        return verify(mobile, challengeId, sms.otpFor(mobile)).andExpect(status().isOk()).andReturnJson();
    }

    private String identityHash() {
        return jdbc.queryForObject("SELECT identity_hash FROM auth_challenges ORDER BY created_at DESC LIMIT 1", String.class);
    }

    private Result initiate(String mobile) throws Exception {
        return new Result(mvc.perform(post("/internal/auth/initiate").header("X-Service-Token", token("bff", BFF_SECRET))
                .header("X-Client-Ip", "203.0.113.7")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"authType\":\"MOBILE_OTP\",\"mobile\":\"" + mobile + "\"}")));
    }

    private Result verify(String mobile, String challengeId, String otp) throws Exception {
        return new Result(mvc.perform(post("/internal/auth/verify").header("X-Service-Token", token("bff", BFF_SECRET))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"authType\":\"MOBILE_OTP\",\"mobile\":\"" + mobile + "\",\"challengeId\":\"" + challengeId
                        + "\",\"otp\":\"" + otp + "\"}")));
    }

    private Result refresh(String refreshToken) throws Exception {
        return new Result(mvc.perform(post("/internal/auth/refresh").header("X-Service-Token", token("bff", BFF_SECRET))
                .contentType(MediaType.APPLICATION_JSON).content("{\"refreshToken\":\"" + refreshToken + "\"}")));
    }

    private Result introspect(String accessToken) throws Exception {
        return new Result(mvc.perform(post("/internal/auth/introspect").header("X-Service-Token", token("bff", BFF_SECRET))
                .contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"" + accessToken + "\"}"))
                .andExpect(status().isOk()));
    }

    private static String token(String caller, String secret) {
        return new ServiceTokenSigner(caller, secret, Duration.ofSeconds(60), Clock.systemUTC()).sign("auth-service");
    }

    /** Small wrapper so tests read naturally and can pull the JSON body out. */
    final class Result {
        private final ResultActions actions;

        Result(ResultActions actions) {
            this.actions = actions;
        }

        Result andExpect(org.springframework.test.web.servlet.ResultMatcher matcher) throws Exception {
            actions.andExpect(matcher);
            return this;
        }

        JsonNode andReturnJson() throws Exception {
            return json.readTree(actions.andReturn().getResponse().getContentAsString());
        }
    }
}
