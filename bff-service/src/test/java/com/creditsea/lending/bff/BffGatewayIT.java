package com.creditsea.lending.bff;

import com.creditsea.lending.commons.security.ServiceTokenSigner;
import com.creditsea.lending.commons.testsupport.MySqlMigrationSupport;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The BFF over HTTP with its real database-driven routing, against MySQL 8.4 and Redis 7 in
 * containers. Auth, Customer and KYC are replaced by one scriptable HTTP stub, so the test can see
 * exactly what the BFF sends downstream and make the downstream misbehave.
 */
@Testcontainers
@SpringBootTest(properties = {
        "BFF_DB_USER=unused", "BFF_DB_PASSWORD=unused", "BFF_REDIS_PASSWORD=",
        "spring.data.redis.username=",
        "spring.profiles.active=dev",
        "SVC_SECRET_BFF=" + BffGatewayIT.BFF_SECRET,
        "SVC_SECRET_EVALUATOR=" + BffGatewayIT.EVALUATOR_SECRET,
        "bff.route-refresh-interval=500ms"
})
@AutoConfigureMockMvc
class BffGatewayIT {

    static final String BFF_SECRET = "bff-secret-at-least-32-bytes-long!!!";
    static final String EVALUATOR_SECRET = "evaluator-secret-at-least-32-bytes!!";

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = MySqlMigrationSupport.mysql("bff_db");

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    static final RSAKey SIGNING_KEY;
    static final Stub STUB;

    static {
        try {
            SIGNING_KEY = new RSAKeyGenerator(2048).keyID("test-key-1").generate();
            STUB = new Stub();
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @DynamicPropertySource
    static void downstreams(DynamicPropertyRegistry registry) {
        registry.add("AUTH_SERVICE_URL", STUB::url);
        registry.add("CUSTOMER_SERVICE_URL", STUB::url);
        registry.add("KYC_SERVICE_URL", STUB::url);
    }

    @AfterAll
    static void stopStub() {
        STUB.server.stop(0);
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;

    final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void resetStub() {
        STUB.reset();
    }

    // ---------------------------------------------------------------- proxying

    @Test
    void forwardsPublicCallsWithInjectedFieldsServiceIdentityAndCorrelationId() throws Exception {
        String mobile = mobile();

        mvc.perform(post("/v1/auth/otp/send").header("X-Request-Id", "req-abc-123")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"mobile\":\"" + mobile + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-Id", "req-abc-123"))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.challengeId").value("challenge-1"))
                .andExpect(jsonPath("$.meta.requestId").value("req-abc-123"))
                .andExpect(jsonPath("$.meta.route").value("auth.otp.send"));

        Stub.Request sent = STUB.last("POST", "/internal/auth/initiate");
        JsonNode body = json.readTree(sent.body());
        assertThat(body.path("mobile").asString()).isEqualTo(mobile);
        assertThat(body.path("authType").asString()).isEqualTo("MOBILE_OTP");     // injected by route config
        assertThat(sent.header("x-request-id")).isEqualTo("req-abc-123");
        assertThat(sent.header("x-client-ip")).isNotBlank();
        assertThat(serviceTokenClaims(sent)).containsEntry("iss", "bff").containsEntry("aud", "auth-service");
    }

    @Test
    void rateLimitsOtpRequestsPerMobileAcrossFormats() throws Exception {
        String mobile = mobile();
        for (String format : List.of(mobile, "+91 " + mobile, "91" + mobile)) {
            sendOtp(format).andExpect(status().isOk());
        }

        sendOtp(mobile).andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("RATE_LIMITED"));
        assertThat(STUB.count("POST", "/internal/auth/initiate")).isEqualTo(3);
    }

    @Test
    void resolvesTheCallersCustomerAndPassesTheEtagThrough() throws Exception {
        User user = customer("KYC_PENDING");

        mvc.perform(get("/v1/customers/me").header("Authorization", user.bearer()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"3\""))
                .andExpect(jsonPath("$.data.customerId").value(user.customerId()));

        Stub.Request sent = STUB.last("GET", "/internal/customers/" + user.customerId());
        assertThat(sent.header("x-user-id")).isEqualTo(user.userId());
        assertThat(sent.header("x-customer-id")).isEqualTo(user.customerId());
        assertThat(sent.header("authorization")).as("user tokens never travel past the BFF").isNull();
    }

    @Test
    void mapsDownstreamErrorCodesToPublicOnes() throws Exception {
        User user = customer("REGISTERED");

        mvc.perform(get("/v1/kyc/status").header("Authorization", user.bearer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("KYC_NOT_STARTED"));
    }

    @Test
    void neverLeaksInternalErrorDetails() throws Exception {
        User user = customer("REGISTERED");
        STUB.on("GET", "/internal/customers/[^/]+", r -> new Stub.Response(500,
                "{\"code\":\"INTERNAL_ERROR\",\"detail\":\"java.sql.SQLException at com.creditsea...\"}"));

        String body = mvc.perform(get("/v1/customers/me").header("Authorization", user.bearer()))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("DOWNSTREAM_ERROR"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("SQLException");
        assertThat(STUB.count("GET", "/internal/customers/" + user.customerId())).as("one GET retry").isEqualTo(2);
    }

    // ---------------------------------------------------------------- aggregation

    @Test
    void homeAggregatesProfileAndKyc() throws Exception {
        User user = customer("KYC_VERIFIED");
        STUB.on("GET", "/internal/kyc/customers/[^/]+/latest",
                r -> Stub.Response.json(200, "{\"status\":\"VERIFIED\",\"provider\":\"CKYC\"}"));

        mvc.perform(get("/v1/home").header("Authorization", user.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.profile.customerId").value(user.customerId()))
                .andExpect(jsonPath("$.data.kyc.status").value("VERIFIED"))
                .andExpect(jsonPath("$.meta.warnings").doesNotExist());
    }

    @Test
    void homeDegradesWhenTheOptionalPartFails() throws Exception {
        User user = customer("REGISTERED");

        // Not started yet: null, and nothing to warn about.
        mvc.perform(get("/v1/home").header("Authorization", user.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.kyc").isEmpty())
                .andExpect(jsonPath("$.meta.warnings").doesNotExist());

        // KYC is down: still a 200 with the profile, plus a warning.
        STUB.on("GET", "/internal/kyc/customers/[^/]+/latest", r -> new Stub.Response(503, "down"));
        mvc.perform(get("/v1/home").header("Authorization", user.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.profile.customerId").value(user.customerId()))
                .andExpect(jsonPath("$.meta.warnings[0]").value("kyc_unavailable"));

        // The profile is required: its failure fails the request.
        STUB.on("GET", "/internal/customers/[^/]+", r -> new Stub.Response(503, "down"));
        mvc.perform(get("/v1/home").header("Authorization", user.bearer()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("DOWNSTREAM_UNAVAILABLE"));
    }

    // ---------------------------------------------------------------- authentication and preconditions

    @Test
    void rejectsMissingInvalidExpiredAndRevokedTokens() throws Exception {
        mvc.perform(get("/v1/customers/me"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("UNAUTHENTICATED"));
        mvc.perform(get("/v1/customers/me").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("UNAUTHENTICATED"));

        RSAKey foreignKey = new RSAKeyGenerator(2048).keyID("test-key-1").generate();
        mvc.perform(get("/v1/customers/me").header("Authorization", "Bearer " + token(foreignKey, "u", "s", Duration.ofMinutes(5))))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("UNAUTHENTICATED"));

        mvc.perform(get("/v1/customers/me").header("Authorization", "Bearer " + token(SIGNING_KEY, "u", "s", Duration.ofMinutes(-1))))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("TOKEN_EXPIRED"));

        User revoked = customer("REGISTERED");
        STUB.revokedSessions.add(revoked.sessionId());
        mvc.perform(get("/v1/customers/me").header("Authorization", revoked.bearer()))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("SESSION_REVOKED"));
        assertThat(STUB.count("GET", "/internal/customers/" + revoked.customerId())).isZero();
    }

    @Test
    void enforcesCustomerPreconditionsBeforeCallingDownstream() throws Exception {
        User notRegistered = user();
        mvc.perform(get("/v1/customers/me").header("Authorization", notRegistered.bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("CUSTOMER_NOT_REGISTERED"));

        User verified = customer("KYC_VERIFIED");
        mvc.perform(post("/v1/kyc/ckyc/initiate").header("Authorization", verified.bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CUSTOMER_STATUS_NOT_ALLOWED"));
        assertThat(STUB.count("POST", "/internal/kyc/ckyc/initiate")).isZero();
    }

    @Test
    void neverRefusesOnAStaleCachedStatus() throws Exception {
        User user = customer("KYC_PENDING");
        mvc.perform(get("/v1/kyc/status").header("Authorization", user.bearer()));   // caches KYC_PENDING

        STUB.customers.put(user.userId(), new String[]{user.customerId(), "KYC_REJECTED"});   // KYC finished meanwhile
        mvc.perform(post("/v1/kyc/ckyc/initiate").header("Authorization", user.bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isAccepted());
    }

    // ---------------------------------------------------------------- routing table

    @Test
    void answersUnknownPathsWrongMethodsAndDisabledRoutes() throws Exception {
        mvc.perform(get("/v1/does-not-exist"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("ROUTE_NOT_FOUND"));
        mvc.perform(delete("/v1/customers/me"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", org.hamcrest.Matchers.containsString("GET")))
                .andExpect(jsonPath("$.error.code").value("METHOD_NOT_ALLOWED"));
        mvc.perform(get("/v1/customers/me/addresses").header("Authorization", customer("REGISTERED").bearer()))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.error.code").value("ROUTE_DISABLED"));
    }

    @Test
    void picksUpRouteChangesMadeDirectlyInTheDatabase() throws Exception {
        String script = Files.read("scripts/sql/add-kyc-history-route.sql");
        jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) connection -> {
            org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(connection,
                    new org.springframework.core.io.ByteArrayResource(script.getBytes(StandardCharsets.UTF_8)));
            return null;
        });
        try {
            User user = customer("KYC_REJECTED");
            STUB.on("GET", "/internal/kyc/customers/[^/]+/requests.*", r -> Stub.Response.json(200, "{\"items\":[]}"));

            awaitStatus(get("/v1/kyc/history").header("Authorization", user.bearer()), 200);
        } finally {
            jdbc.update("DELETE FROM routes WHERE route_key = 'kyc.history'");
        }
        awaitStatus(get("/v1/kyc/history").header("Authorization", customer("REGISTERED").bearer()), 404);
    }

    // ---------------------------------------------------------------- admin API

    @Test
    void adminApiRequiresAServiceToken() throws Exception {
        mvc.perform(get("/internal/admin/routes")).andExpect(status().isUnauthorized());
        // right caller name, wrong secret
        mvc.perform(get("/internal/admin/routes").header(ServiceTokenSigner.HEADER,
                        new ServiceTokenSigner("evaluator", BFF_SECRET, Duration.ofSeconds(60), Clock.systemUTC()).sign("bff")))
                .andExpect(status().isUnauthorized());
        // valid token, but minted for another service
        mvc.perform(get("/internal/admin/routes").header(ServiceTokenSigner.HEADER,
                        new ServiceTokenSigner("evaluator", EVALUATOR_SECRET, Duration.ofSeconds(60), Clock.systemUTC()).sign("kyc-service")))
                .andExpect(status().isUnauthorized());
        mvc.perform(admin(get("/internal/admin/routes")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.routeKey == 'home')].mode").value("AGGREGATE"));
    }

    @Test
    void adminCreatesChangesAndDeletesRoutesWithAudit() throws Exception {
        String routeKey = "test.slow." + UUID.randomUUID().toString().substring(0, 8);
        STUB.on("GET", "/slow", r -> {
            sleep(1500);
            return Stub.Response.json(200, "{}");
        });
        STUB.on("GET", "/fast", r -> Stub.Response.json(200, "{\"ok\":true}"));

        mvc.perform(admin(post("/internal/admin/routes")).contentType(MediaType.APPLICATION_JSON).content("""
                        {"routeKey":"%s","method":"GET","pathPattern":"/v1/test/%s","timeoutMs":300,
                         "targets":[{"serviceCode":"KYC","method":"GET","pathTemplate":"/slow"}]}"""
                        .formatted(routeKey, routeKey)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.usable").value(true));

        mvc.perform(get("/v1/test/" + routeKey))
                .andExpect(status().isGatewayTimeout()).andExpect(jsonPath("$.error.code").value("DOWNSTREAM_TIMEOUT"));

        mvc.perform(admin(patch("/internal/admin/routes/" + routeKey)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));
        mvc.perform(get("/v1/test/" + routeKey))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.error.code").value("ROUTE_DISABLED"));

        mvc.perform(admin(delete("/internal/admin/routes/" + routeKey))).andExpect(status().isNoContent());
        mvc.perform(get("/v1/test/" + routeKey)).andExpect(status().isNotFound());

        assertThat(jdbc.queryForList("SELECT action FROM route_config_audit WHERE entity_id = ? ORDER BY id",
                String.class, routeKey)).containsExactly("CREATE", "DISABLE", "DELETE");
        assertThat(jdbc.queryForObject("SELECT DISTINCT changed_by FROM route_config_audit WHERE entity_id = ?",
                String.class, routeKey)).isEqualTo("service:evaluator");
    }

    @Test
    void adminRejectsRoutesThatCollideWithExistingOnes() throws Exception {
        mvc.perform(admin(post("/internal/admin/routes")).contentType(MediaType.APPLICATION_JSON).content("""
                        {"routeKey":"dup.home","method":"GET","pathPattern":"/v1/home",
                         "targets":[{"serviceCode":"KYC","method":"GET","pathTemplate":"/fast"}]}"""))
                .andExpect(status().isConflict());
    }

    // ---------------------------------------------------------------- helpers

    record User(String userId, String sessionId, String customerId, String token) {
        String bearer() {
            return "Bearer " + token;
        }
    }

    User user() throws Exception {
        String userId = UUID.randomUUID().toString();
        String sessionId = UUID.randomUUID().toString();
        return new User(userId, sessionId, null, token(SIGNING_KEY, userId, sessionId, Duration.ofMinutes(15)));
    }

    User customer(String status) throws Exception {
        User user = user();
        String customerId = UUID.randomUUID().toString();
        STUB.customers.put(user.userId(), new String[]{customerId, status});
        return new User(user.userId(), user.sessionId(), customerId, user.token());
    }

    static String token(RSAKey key, String userId, String sessionId, Duration validity) throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer("creditsea-auth").audience("creditsea-bff").subject(userId)
                .claim("sid", sessionId).claim("amr", List.of("mobile_otp"))
                .issueTime(Date.from(now.minusSeconds(60))).expirationTime(Date.from(now.plus(validity)))
                .jwtID(UUID.randomUUID().toString()).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID())
                .type(JOSEObjectType.JWT).build(), claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    static String mobile() {
        return "9" + String.format("%09d", (long) (Math.random() * 1_000_000_000L));
    }

    ResultActions sendOtp(String mobile) throws Exception {
        return mvc.perform(post("/v1/auth/otp/send").contentType(MediaType.APPLICATION_JSON)
                .content("{\"mobile\":\"" + mobile + "\"}"));
    }

    static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
        return request.header(ServiceTokenSigner.HEADER,
                new ServiceTokenSigner("evaluator", EVALUATOR_SECRET, Duration.ofSeconds(60), Clock.systemUTC()).sign("bff"));
    }

    Map<String, Object> serviceTokenClaims(Stub.Request request) {
        String token = request.header(ServiceTokenSigner.HEADER.toLowerCase());
        assertThat(token).isNotBlank();
        String payload = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
        Map<String, Object> claims = new LinkedHashMap<>();
        json.readTree(payload).properties().forEach(e -> claims.put(e.getKey(),
                e.getValue().isArray() ? e.getValue().get(0).asString() : e.getValue().asString()));
        return claims;
    }

    void awaitStatus(MockHttpServletRequestBuilder request, int expected) throws Exception {
        long deadline = System.currentTimeMillis() + 10_000;
        int last;
        do {
            last = mvc.perform(request).andReturn().getResponse().getStatus();
            if (last == expected) {
                return;
            }
            sleep(200);
        } while (System.currentTimeMillis() < deadline);
        assertThat(last).as("status after waiting for the route change to be picked up").isEqualTo(expected);
    }

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Reads a file from the repository root (tests run from the module directory). */
    static final class Files {
        static String read(String relative) throws IOException {
            java.nio.file.Path path = java.nio.file.Path.of("..", relative);
            return java.nio.file.Files.readString(path);
        }
    }

    /** A scriptable stand-in for Auth, Customer and KYC. Records every request it receives. */
    static final class Stub {

        record Request(String method, String path, Map<String, String> headers, String body) {
            String header(String name) {
                return headers.get(name.toLowerCase());
            }
        }

        record Response(int status, String body, String contentType, Map<String, String> headers) {
            Response(int status, String body) {
                this(status, body, status >= 400 ? "application/problem+json" : "application/json", Map.of());
            }

            static Response json(int status, String body) {
                return new Response(status, body, "application/json", Map.of());
            }

            static Response problem(int status, String code) {
                return new Response(status, "{\"status\":" + status + ",\"code\":\"" + code + "\",\"detail\":\"x\"}");
            }
        }

        record Handler(String method, Pattern path, Function<Request, Response> respond) {
        }

        final HttpServer server;
        final List<Handler> handlers = new CopyOnWriteArrayList<>();
        final List<Request> requests = new CopyOnWriteArrayList<>();
        final Map<String, String[]> customers = new ConcurrentHashMap<>();
        final Set<String> revokedSessions = ConcurrentHashMap.newKeySet();

        Stub() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/", this::handle);
            server.start();
            reset();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        /** Later registrations win, so a test can override a default. */
        void on(String method, String pathRegex, Function<Request, Response> respond) {
            handlers.addFirst(new Handler(method, Pattern.compile(pathRegex), respond));
        }

        void reset() {
            handlers.clear();
            requests.clear();
            on("GET", "/\\.well-known/jwks\\.json",
                    r -> Response.json(200, new JWKSet(SIGNING_KEY.toPublicJWK()).toString()));
            on("POST", "/internal/auth/introspect", this::introspect);
            on("POST", "/internal/auth/initiate", r -> Response.json(200,
                    "{\"challengeId\":\"challenge-1\",\"destination\":\"XXXXXX3210\",\"expiresInSeconds\":300}"));
            on("GET", "/internal/customers/by-user/([^/]+)", r -> {
                String[] customer = customers.get(r.path().substring(r.path().lastIndexOf('/') + 1));
                return customer == null ? Response.problem(404, "CUSTOMER_NOT_FOUND") : Response.json(200,
                        "{\"customerId\":\"%s\",\"userId\":\"x\",\"status\":\"%s\",\"version\":3}".formatted(customer[0], customer[1]));
            });
            on("GET", "/internal/customers/([^/]+)", r -> new Response(200,
                    "{\"customerId\":\"" + r.path().substring(r.path().lastIndexOf('/') + 1) + "\",\"fullName\":\"Rahul Sharma\"}",
                    "application/json", Map.of("ETag", "\"3\"")));
            on("GET", "/internal/kyc/customers/[^/]+/latest", r -> Response.problem(404, "KYC_NOT_FOUND"));
            on("POST", "/internal/kyc/ckyc/initiate", r -> Response.json(202, "{\"kycRequestId\":\"k1\",\"status\":\"PENDING\"}"));
        }

        private Response introspect(Request request) {
            String token = JsonMapper.builder().build().readTree(request.body()).path("token").asString();
            try {
                JWTClaimsSet claims = SignedJWT.parse(token).getJWTClaimsSet();
                String sessionId = claims.getStringClaim("sid");
                boolean active = !revokedSessions.contains(sessionId);
                return Response.json(200, active
                        ? "{\"active\":true,\"userId\":\"%s\",\"sessionId\":\"%s\",\"authType\":\"MOBILE_OTP\",\"expiresAt\":\"%s\"}"
                        .formatted(claims.getSubject(), sessionId, claims.getExpirationTime().toInstant())
                        : "{\"active\":false}");
            } catch (java.text.ParseException e) {
                return Response.json(200, "{\"active\":false}");
            }
        }

        Request last(String method, String path) {
            return requests.reversed().stream().filter(r -> r.method().equals(method) && r.path().equals(path))
                    .findFirst().orElseThrow(() -> new AssertionError("no " + method + " " + path + " received"));
        }

        long count(String method, String path) {
            return requests.stream().filter(r -> r.method().equals(method) && r.path().equals(path)).count();
        }

        private void handle(HttpExchange exchange) throws IOException {
            try (exchange) {
                Map<String, String> headers = new LinkedHashMap<>();
                exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), v.getFirst()));
                Request request = new Request(exchange.getRequestMethod(), exchange.getRequestURI().getPath(), headers,
                        new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                requests.add(request);
                Response response = handlers.stream()
                        .filter(h -> h.method().equals(request.method()) && h.path().matcher(request.path()).matches())
                        .findFirst().map(h -> h.respond().apply(request))
                        .orElse(Response.problem(404, "NOT_FOUND"));
                byte[] body = response.body().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", response.contentType());
                response.headers().forEach(exchange.getResponseHeaders()::add);
                exchange.sendResponseHeaders(response.status(), body.length == 0 ? -1 : body.length);
                if (body.length > 0) {
                    exchange.getResponseBody().write(body);
                }
            } catch (RuntimeException e) {
                // a slow handler whose caller gave up: nothing to do
            }
        }
    }
}
