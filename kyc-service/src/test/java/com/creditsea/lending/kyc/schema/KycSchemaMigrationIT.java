package com.creditsea.lending.kyc.schema;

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

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Applies the real kyc_db migrations to MySQL 8.4 and checks the constraints the design relies on. */
@Testcontainers
class KycSchemaMigrationIT {

    static final String CKYC_CONFIG = "01936f4e-0000-7000-8000-00000000c001";

    @Container
    static final MySQLContainer MYSQL = MySqlMigrationSupport.mysql("kyc_db");

    static JdbcTemplate jdbc;
    static MigrateResult migration;

    @BeforeAll
    static void migrate() {
        migration = MySqlMigrationSupport.migrate(MYSQL, Map.of());
        jdbc = MySqlMigrationSupport.jdbc(MYSQL);
    }

    @Test
    void appliesAllMigrationsAndSeedsTheKycCatalogue() {
        assertThat(migration.success).isTrue();
        assertThat(jdbc.queryForList("SELECT code FROM kyc_types WHERE enabled", String.class)).containsExactly("CKYC");
        assertThat(jdbc.queryForList("SELECT code FROM kyc_types", String.class)).contains(
                "OKYC", "AADHAAR_OFFLINE_XML", "DIGILOCKER", "VIDEO_KYC", "PAN_VERIFICATION");
        assertThat(jdbc.queryForObject("SELECT params->>'$.nameMatchThreshold' FROM kyc_type_configs WHERE id = ?",
                String.class, CKYC_CONFIG)).isEqualTo("0.85");
    }

    @Test
    void atMostOneInFlightAttemptPerCustomer() {
        String customer = Ids.newId();
        String first = insertRequest(customer, "CKYC", 1, "IN_PROGRESS", CKYC_CONFIG);

        assertViolates("uk_request_one_in_flight", () -> insertRequest(customer, "CKYC", 2, "IN_PROGRESS", CKYC_CONFIG));

        jdbc.update("UPDATE kyc_requests SET status = 'REJECTED', decision_reason = 'NAME_MISMATCH', completed_at = NOW(3) WHERE id = ?", first);
        insertRequest(customer, "CKYC", 2, "IN_PROGRESS", CKYC_CONFIG);   // retry after rejection
    }

    @Test
    void attemptNumbersAreUniquePerCustomerAndType() {
        String customer = Ids.newId();
        insertRequest(customer, "CKYC", 1, "FAILED", CKYC_CONFIG);

        assertViolates("uk_request_attempt", () -> insertRequest(customer, "CKYC", 1, "REJECTED", CKYC_CONFIG));
    }

    @Test
    void finishedAttemptMustRecordWhenItFinished() {
        String request = insertRequest(Ids.newId(), "CKYC", 1, "IN_PROGRESS", CKYC_CONFIG);

        assertViolates("ck_request_terminal", () -> jdbc.update("UPDATE kyc_requests SET status = 'VERIFIED' WHERE id = ?", request));
    }

    @Test
    void oneActiveConfigPerTypeAndPartnerWithPerLenderOverrides() {
        assertViolates("uk_config_one_active", () -> insertConfig("CKYC", "DEFAULT", 2, true));

        insertConfig("CKYC", "DEFAULT", 2, false);          // a new version staged inactive
        insertConfig("CKYC", "LENDER_ACME", 1, true);       // a lender-specific override
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM kyc_type_configs WHERE kyc_type = 'CKYC' AND active",
                Integer.class)).isEqualTo(2);
    }

    @Test
    void aNewKycTypeNeedsOnlyRowsNotDdl() {
        jdbc.update("UPDATE kyc_types SET enabled = TRUE WHERE code = 'VIDEO_KYC'");
        String config = insertConfig("VIDEO_KYC", "DEFAULT", 1, true);
        String request = insertRequest(Ids.newId(), "VIDEO_KYC", 1, "IN_PROGRESS", config);

        String step = Ids.newId();
        jdbc.update("INSERT INTO kyc_request_steps (id, request_id, step_name, seq, status) VALUES (?, ?, 'AGENT_SESSION', 1, 'SUCCEEDED')", step, request);
        jdbc.update("INSERT INTO kyc_provider_exchanges (id, request_id, step_id, provider_code, operation, request_enc, outcome) VALUES (?, ?, ?, 'VKYC_VENDOR', 'CREATE_SESSION', 'v1:req', 'SUCCESS')",
                Ids.newId(), request, step);
        jdbc.update("INSERT INTO kyc_match_results (id, request_id, attribute, algorithm, score, threshold, passed) VALUES (?, ?, 'FACE', 'FACE_MATCH_V2', 0.9400, 0.8000, TRUE)",
                Ids.newId(), request);
        jdbc.update("INSERT INTO kyc_documents (id, request_id, doc_type, storage_ref, metadata) VALUES (?, ?, 'VIDEO', 's3://kyc/video/1.mp4', JSON_OBJECT('durationSeconds', 312))",
                Ids.newId(), request);
        jdbc.update("UPDATE kyc_requests SET status = 'VERIFIED', completed_at = NOW(3) WHERE id = ?", request);
        jdbc.update("INSERT INTO kyc_results (request_id, kyc_type, decision, extracted_data_enc) VALUES (?, 'VIDEO_KYC', 'VERIFIED', 'v1:data')", request);

        assertThat(jdbc.queryForObject("SELECT decision FROM kyc_results WHERE request_id = ?", String.class, request)).isEqualTo("VERIFIED");
    }

    @Test
    void stepsAreOrderedPerAttempt() {
        String request = insertRequest(Ids.newId(), "CKYC", 1, "IN_PROGRESS", CKYC_CONFIG);
        String sql = "INSERT INTO kyc_request_steps (id, request_id, step_name, seq) VALUES (?, ?, ?, ?)";
        jdbc.update(sql, Ids.newId(), request, "SEARCH", 1);

        assertViolates("uk_step_seq", () -> jdbc.update(sql, Ids.newId(), request, "DOWNLOAD", 1));
    }

    @Test
    void matchScoresStayWithinZeroAndOne() {
        String request = insertRequest(Ids.newId(), "CKYC", 1, "IN_PROGRESS", CKYC_CONFIG);

        assertViolates("ck_match_score", () -> jdbc.update(
                "INSERT INTO kyc_match_results (id, request_id, attribute, algorithm, score, passed) VALUES (?, ?, 'NAME', 'JW', 1.2, TRUE)",
                Ids.newId(), request));
    }

    @Test
    void effectiveStatusOnlyHoldsDecisions() {
        String request = insertRequest(Ids.newId(), "CKYC", 1, "FAILED", CKYC_CONFIG);
        String customer = jdbc.queryForObject("SELECT customer_id FROM kyc_requests WHERE id = ?", String.class, request);

        assertViolates("ck_status_effective", () -> jdbc.update(
                "INSERT INTO kyc_customer_status (customer_id, latest_request_id, latest_status, effective_request_id, effective_status) VALUES (?, ?, 'FAILED', ?, 'FAILED')",
                customer, request, request));
    }

    @Test
    void outboxEventIdsAreUnique() {
        String eventId = Ids.newId();
        String sql = "INSERT INTO outbox_events (event_id, aggregate_type, aggregate_id, event_type, payload_enc) VALUES (?, 'CUSTOMER', ?, 'KYC_VERIFIED', 'v1:payload')";
        jdbc.update(sql, eventId, Ids.newId());

        assertViolates("uk_outbox_event", () -> jdbc.update(sql, eventId, Ids.newId()));
    }

    private String insertRequest(String customerId, String type, int attempt, String status, String configId) {
        String id = Ids.newId();
        boolean terminal = !"IN_PROGRESS".equals(status);
        jdbc.update("""
                INSERT INTO kyc_requests (id, customer_id, kyc_type, attempt_no, config_id, provider_code, status, requested_by, completed_at)
                VALUES (?, ?, ?, ?, ?, 'MOCK_CERSAI', ?, 'test', IF(?, NOW(3), NULL))""",
                id, customerId, type, attempt, configId, status, terminal);
        return id;
    }

    private String insertConfig(String type, String partner, int version, boolean active) {
        String id = Ids.newId();
        jdbc.update("INSERT INTO kyc_type_configs (id, kyc_type, partner_code, provider_code, params, config_version, active) VALUES (?, ?, ?, 'MOCK', JSON_OBJECT(), ?, ?)",
                id, type, partner, version, active);
        return id;
    }

    static void assertViolates(String constraint, Runnable statement) {
        assertThatThrownBy(statement::run).isInstanceOf(DataAccessException.class).hasMessageContaining(constraint);
    }
}
