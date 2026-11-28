package com.creditsea.lending.auth.schema;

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

/** Applies the real auth_db migrations to MySQL 8.4 and checks the constraints the design relies on. */
@Testcontainers
class AuthSchemaMigrationIT {

    @Container
    static final MySQLContainer MYSQL = MySqlMigrationSupport.mysql("auth_db");

    static JdbcTemplate jdbc;
    static MigrateResult migration;

    @BeforeAll
    static void migrate() {
        migration = MySqlMigrationSupport.migrate(MYSQL, Map.of());
        jdbc = MySqlMigrationSupport.jdbc(MYSQL);
    }

    @Test
    void appliesAllMigrations() {
        assertThat(migration.success).isTrue();
        assertThat(migration.migrationsExecuted).isEqualTo(2);
        assertThat(jdbc.queryForList("SHOW TABLES", String.class)).contains(
                "users", "auth_method_config", "auth_identities", "auth_credentials", "auth_challenges",
                "identity_lockouts", "sessions", "refresh_tokens", "auth_audit_events");
    }

    @Test
    void seedsMobileOtpWithAssignmentLimits() {
        Map<String, Object> row = jdbc.queryForMap("""
                SELECT enabled, params->>'$.otpLength' len, params->>'$.ttlSeconds' ttl,
                       params->>'$.maxAttempts' attempts, params->>'$.resendCooldownSeconds' cooldown
                FROM auth_method_config WHERE auth_type = 'MOBILE_OTP'""");
        assertThat(row).containsEntry("enabled", true).containsEntry("len", "6").containsEntry("ttl", "300")
                .containsEntry("attempts", "3").containsEntry("cooldown", "30");
    }

    @Test
    void anIdentityValueBelongsToExactlyOneUser() {
        String hash = "a".repeat(64);
        insertIdentity(insertUser(), "MOBILE", hash);

        assertViolates("uk_identity_value", () -> insertIdentity(insertUser(), "MOBILE", hash));
    }

    @Test
    void oneUserMayHoldSeveralIdentitiesAndANewMethodNeedsOnlyRows() {
        String user = insertUser();
        insertIdentity(user, "MOBILE", "b".repeat(64));

        // Email OTP arriving later: a config row and an identity row, no DDL.
        jdbc.update("INSERT INTO auth_method_config (auth_type, identity_type, enabled, params) VALUES ('EMAIL_OTP_TEST', 'EMAIL', TRUE, JSON_OBJECT('ttlSeconds', 600))");
        String email = insertIdentity(user, "EMAIL", "c".repeat(64));
        // MPIN arriving later: a credential row with a hash and method attributes.
        jdbc.update("INSERT INTO auth_credentials (id, user_id, identity_id, auth_type, secret_hash, attributes) VALUES (?, ?, ?, 'MPIN', '$argon2id$v=19$...', JSON_OBJECT('digits', 4))",
                Ids.newId(), user, email);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM auth_identities WHERE user_id = ?", Integer.class, user)).isEqualTo(2);
    }

    @Test
    void identityMustBelongToAnExistingUser() {
        assertViolates("fk_identity_user", () -> insertIdentity(Ids.newId(), "MOBILE", "d".repeat(64)));
    }

    @Test
    void challengeCannotExceedItsAttemptLimitOrHaveUnknownStatus() {
        assertViolates("ck_challenge_attempts", () -> insertChallenge("PENDING", 4, 3));
        assertViolates("ck_challenge_status", () -> insertChallenge("LOST", 0, 3));
        insertChallenge("EXHAUSTED", 3, 3);
    }

    @Test
    void refreshTokenHashesAreUniqueAndSessionsAreIndependent() {
        String user = insertUser();
        String identity = insertIdentity(user, "MOBILE", "e".repeat(64));
        String phone = insertSession(user, identity);
        String laptop = insertSession(user, identity);
        insertRefreshToken(phone, "f".repeat(64));
        insertRefreshToken(laptop, "0".repeat(64));

        assertViolates("uk_refresh_token_hash", () -> insertRefreshToken(laptop, "f".repeat(64)));

        jdbc.update("UPDATE sessions SET revoked_at = NOW(3), revoke_reason = 'LOGOUT' WHERE id = ?", phone);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sessions WHERE user_id = ? AND revoked_at IS NULL",
                Integer.class, user)).isEqualTo(1);
    }

    @Test
    void userStatusIsConstrained() {
        assertViolates("ck_users_status", () -> jdbc.update("INSERT INTO users (id, status) VALUES (?, 'DELETED')", Ids.newId()));
    }

    private String insertUser() {
        String id = Ids.newId();
        jdbc.update("INSERT INTO users (id) VALUES (?)", id);
        return id;
    }

    private String insertIdentity(String userId, String type, String hash) {
        String id = Ids.newId();
        jdbc.update("INSERT INTO auth_identities (id, user_id, identity_type, value_hash, value_enc, value_masked) VALUES (?, ?, ?, ?, 'v1:cipher', 'XXXXXX0000')",
                id, userId, type, hash);
        return id;
    }

    private void insertChallenge(String status, int attempts, int max) {
        jdbc.update("""
                INSERT INTO auth_challenges (id, auth_type, identity_type, identity_hash, secret_hash, status, attempt_count, max_attempts, expires_at)
                VALUES (?, 'MOBILE_OTP', 'MOBILE', ?, ?, ?, ?, ?, NOW(3) + INTERVAL 5 MINUTE)""",
                Ids.newId(), "1".repeat(64), "2".repeat(64), status, attempts, max);
    }

    private String insertSession(String userId, String identityId) {
        String id = Ids.newId();
        jdbc.update("INSERT INTO sessions (id, user_id, identity_id, auth_type, expires_at) VALUES (?, ?, ?, 'MOBILE_OTP', NOW(3) + INTERVAL 30 DAY)",
                id, userId, identityId);
        return id;
    }

    private void insertRefreshToken(String sessionId, String hash) {
        jdbc.update("INSERT INTO refresh_tokens (id, session_id, token_hash, expires_at) VALUES (?, ?, ?, NOW(3) + INTERVAL 30 DAY)",
                Ids.newId(), sessionId, hash);
    }

    static void assertViolates(String constraint, Runnable statement) {
        assertThatThrownBy(statement::run).isInstanceOf(DataAccessException.class).hasMessageContaining(constraint);
    }
}
