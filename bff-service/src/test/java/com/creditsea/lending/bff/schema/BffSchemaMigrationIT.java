package com.creditsea.lending.bff.schema;

import com.creditsea.lending.commons.id.Ids;
import com.creditsea.lending.commons.testsupport.MySqlMigrationSupport;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Applies the real bff_db migrations (with seed routes) to MySQL 8.4 and checks the routing model. */
@Testcontainers
class BffSchemaMigrationIT {

    /** The change-detection query the BFF polls to notice config edits, including hand-written SQL. */
    static final String CONFIG_FINGERPRINT = """
            SELECT CONCAT_WS('|',
              (SELECT COUNT(*) FROM routes),              (SELECT MAX(updated_at) FROM routes),
              (SELECT COUNT(*) FROM route_targets),       (SELECT MAX(updated_at) FROM route_targets),
              (SELECT COUNT(*) FROM route_rules),         (SELECT MAX(updated_at) FROM route_rules),
              (SELECT COUNT(*) FROM downstream_services), (SELECT MAX(updated_at) FROM downstream_services),
              (SELECT COUNT(*) FROM error_mappings),      (SELECT MAX(updated_at) FROM error_mappings))""";

    @Container
    static final MySQLContainer MYSQL = MySqlMigrationSupport.mysql("bff_db");

    static JdbcTemplate jdbc;
    static MigrateResult migration;

    @BeforeAll
    static void migrate() {
        migration = MySqlMigrationSupport.migrate(MYSQL, Map.of(
                "auth_service_url", "http://auth-service:8081",
                "customer_service_url", "http://customer-service:8082",
                "kyc_service_url", "http://kyc-service:8083"));
        jdbc = MySqlMigrationSupport.jdbc(MYSQL);
    }

    @Test
    void seedsDownstreamAddressesFromConfigurationNotCode() {
        assertThat(migration.success).isTrue();
        assertThat(jdbc.queryForObject("SELECT base_url FROM downstream_services WHERE code = 'KYC'", String.class))
                .isEqualTo("http://kyc-service:8083");
    }

    @Test
    void seedsEveryMandatoryPublicApi() {
        List<String> enabled = jdbc.queryForList(
                "SELECT CONCAT(http_method, ' ', path_pattern) FROM routes WHERE enabled", String.class);

        assertThat(enabled).contains(
                "POST /v1/auth/otp/send", "POST /v1/auth/otp/verify", "POST /v1/auth/token/refresh",
                "POST /v1/auth/logout", "POST /v1/customers/register", "GET /v1/customers/me",
                "PATCH /v1/customers/me", "POST /v1/kyc/ckyc/initiate", "GET /v1/kyc/status", "GET /v1/home");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM routes WHERE path_pattern = '/v1/kyc/history'", Integer.class))
                .as("left for the live 'add a route without redeploy' demonstration").isZero();
        assertThat(jdbc.queryForObject("SELECT enabled FROM routes WHERE route_key = 'customer.addresses'", Boolean.class))
                .as("seeded disabled to demonstrate ROUTE_DISABLED").isFalse();
    }

    @Test
    void everyRouteHasATargetAndProtectedRoutesStartWithAuth() {
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM routes r WHERE NOT EXISTS (SELECT 1 FROM route_targets t WHERE t.route_id = r.id)",
                Integer.class)).isZero();
        assertThat(jdbc.queryForList("""
                SELECT r.route_key FROM routes r
                JOIN route_rules rr ON rr.route_id = r.id AND rr.phase = 'PRE' AND rr.execution_order = 1
                WHERE rr.rule_type = 'AUTH_REQUIRED' ORDER BY r.route_key""", String.class))
                .containsExactly("auth.logout", "customer.addresses", "customer.me.get", "customer.me.update",
                        "customer.register", "home", "kyc.ckyc.initiate", "kyc.status");
    }

    @Test
    void ckycInitiateRequiresARegisteredOrRejectedCustomer() {
        String allowed = jdbc.queryForObject("""
                SELECT rr.params->>'$.allowed' FROM route_rules rr JOIN routes r ON r.id = rr.route_id
                WHERE r.route_key = 'kyc.ckyc.initiate' AND rr.rule_type = 'CUSTOMER_STATUS_IN'""", String.class);
        assertThat(allowed).isEqualTo("[\"REGISTERED\", \"KYC_REJECTED\"]");
    }

    @Test
    void homeAggregatesProfileAndKycWithKycOptional() {
        List<Map<String, Object>> targets = jdbc.queryForList("""
                SELECT t.service_code, t.response_key, t.required FROM route_targets t JOIN routes r ON r.id = t.route_id
                WHERE r.route_key = 'home' ORDER BY t.target_order""");
        assertThat(targets).extracting(t -> t.get("response_key")).containsExactly("profile", "kyc");
        assertThat(targets).extracting(t -> t.get("required")).containsExactly(true, false);
    }

    @Test
    void addingAPublicApiIsTwoInsertsAndChangesTheConfigFingerprint() {
        String before = jdbc.queryForObject(CONFIG_FINGERPRINT, String.class);

        String route = Ids.newId();
        jdbc.update("INSERT INTO routes (id, route_key, http_method, path_pattern) VALUES (?, 'kyc.history.test', 'GET', '/v1/kyc/history-test')", route);
        jdbc.update("INSERT INTO route_targets (id, route_id, service_code, http_method, path_template) VALUES (?, ?, 'KYC', 'GET', '/internal/kyc/customers/{customerId}/requests')",
                Ids.newId(), route);

        assertThat(jdbc.queryForObject(CONFIG_FINGERPRINT, String.class)).isNotEqualTo(before);
    }

    @Test
    void theDocumentedLiveDemoScriptPublishesKycHistory() throws Exception {
        String before = jdbc.queryForObject(CONFIG_FINGERPRINT, String.class);
        String script = Files.readString(Path.of("../scripts/sql/add-kyc-history-route.sql"));
        try (Connection connection = jdbc.getDataSource().getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ByteArrayResource(script.getBytes(StandardCharsets.UTF_8)));
        }
        try {
            assertThat(jdbc.queryForList("""
                    SELECT CONCAT(rr.phase, rr.execution_order, ':', rr.rule_type) FROM route_rules rr
                    JOIN routes r ON r.id = rr.route_id WHERE r.route_key = 'kyc.history' ORDER BY rr.execution_order""", String.class))
                    .containsExactly("PRE1:AUTH_REQUIRED", "PRE2:CUSTOMER_STATUS_IN");
            assertThat(jdbc.queryForObject("""
                    SELECT t.path_template FROM route_targets t JOIN routes r ON r.id = t.route_id
                    WHERE r.route_key = 'kyc.history'""", String.class))
                    .isEqualTo("/internal/kyc/customers/{customerId}/requests");
            assertThat(jdbc.queryForObject(CONFIG_FINGERPRINT, String.class)).isNotEqualTo(before);
        } finally {
            jdbc.update("DELETE FROM routes WHERE route_key = 'kyc.history'");   // keep the seed assertions independent
        }
    }

    @Test
    void disablingARouteChangesTheFingerprintWithoutDeletingIt() throws InterruptedException {
        String before = jdbc.queryForObject(CONFIG_FINGERPRINT, String.class);
        Thread.sleep(5);   // updated_at has millisecond precision
        jdbc.update("UPDATE routes SET enabled = FALSE WHERE route_key = 'home'");

        assertThat(jdbc.queryForObject(CONFIG_FINGERPRINT, String.class)).isNotEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM route_targets t JOIN routes r ON r.id = t.route_id WHERE r.route_key = 'home'",
                Integer.class)).isEqualTo(2);
        jdbc.update("UPDATE routes SET enabled = TRUE WHERE route_key = 'home'");
    }

    @Test
    void aMethodAndPathCanOnlyBeRoutedOnce() {
        assertViolates("uk_route_endpoint", () -> jdbc.update(
                "INSERT INTO routes (id, route_key, http_method, path_pattern) VALUES (?, 'dup', 'GET', '/v1/kyc/status')", Ids.newId()));
    }

    @Test
    void ruleOrderIsUniqueWithinAPhase() {
        String route = jdbc.queryForObject("SELECT id FROM routes WHERE route_key = 'kyc.status'", String.class);

        assertViolates("uk_rule_order", () -> jdbc.update(
                "INSERT INTO route_rules (id, route_id, rule_type, phase, execution_order, params) VALUES (?, ?, 'RATE_LIMIT', 'PRE', 1, JSON_OBJECT())",
                Ids.newId(), route));
    }

    @Test
    void retriesAreRefusedForNonIdempotentTargets() {
        String route = jdbc.queryForObject("SELECT id FROM routes WHERE route_key = 'customer.register'", String.class);

        assertViolates("ck_target_retry", () -> jdbc.update(
                "INSERT INTO route_targets (id, route_id, target_order, service_code, http_method, path_template, retry_attempts) VALUES (?, ?, 2, 'CUSTOMER', 'POST', '/internal/x', 2)",
                Ids.newId(), route));
    }

    @Test
    void targetsMustPointAtAKnownServiceAndAbsolutePath() {
        String route = jdbc.queryForObject("SELECT id FROM routes WHERE route_key = 'kyc.status'", String.class);

        assertViolates("fk_target_service", () -> jdbc.update(
                "INSERT INTO route_targets (id, route_id, target_order, service_code, http_method, path_template) VALUES (?, ?, 5, 'PAYMENTS', 'GET', '/internal/x')",
                Ids.newId(), route));
        assertViolates("ck_target_path", () -> jdbc.update(
                "INSERT INTO route_targets (id, route_id, target_order, service_code, http_method, path_template) VALUES (?, ?, 6, 'KYC', 'GET', 'internal/x')",
                Ids.newId(), route));
    }

    @Test
    void deletingARouteRemovesItsTargetsAndRules() {
        String route = Ids.newId();
        jdbc.update("INSERT INTO routes (id, route_key, http_method, path_pattern) VALUES (?, 'temp', 'GET', '/v1/temp')", route);
        jdbc.update("INSERT INTO route_targets (id, route_id, service_code, http_method, path_template) VALUES (?, ?, 'KYC', 'GET', '/internal/temp')", Ids.newId(), route);
        jdbc.update("INSERT INTO route_rules (id, route_id, rule_type, execution_order, params) VALUES (?, ?, 'AUTH_REQUIRED', 1, JSON_OBJECT())", Ids.newId(), route);

        jdbc.update("DELETE FROM routes WHERE id = ?", route);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM route_targets WHERE route_id = ?", Integer.class, route)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM route_rules WHERE route_id = ?", Integer.class, route)).isZero();
    }

    static void assertViolates(String constraint, Runnable statement) {
        assertThatThrownBy(statement::run).isInstanceOf(DataAccessException.class).hasMessageContaining(constraint);
    }
}
