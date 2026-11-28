package com.creditsea.lending.customer.schema;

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
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Applies the real customer_db migrations to MySQL 8.4 and checks the constraints the design relies on. */
@Testcontainers
class CustomerSchemaMigrationIT {

    @Container
    static final MySQLContainer MYSQL = MySqlMigrationSupport.mysql("customer_db");

    static JdbcTemplate jdbc;
    static MigrateResult migration;
    static final AtomicInteger SEQ = new AtomicInteger();

    @BeforeAll
    static void migrate() {
        migration = MySqlMigrationSupport.migrate(MYSQL, Map.of());
        jdbc = MySqlMigrationSupport.jdbc(MYSQL);
    }

    @Test
    void appliesAllMigrations() {
        assertThat(migration.success).isTrue();
        assertThat(jdbc.queryForList("SHOW TABLES", String.class)).contains(
                "customers", "customer_addresses", "customer_status_history", "idempotency_records");
    }

    @Test
    void exactlyOneCustomerPerAuthUser() {
        String user = Ids.newId();
        insertCustomer(user, uniqueHash());

        assertViolates("uk_customer_user", () -> insertCustomer(user, uniqueHash()));
    }

    @Test
    void panIsUniqueThroughItsBlindIndex() {
        String panHash = uniqueHash();
        insertCustomer(Ids.newId(), panHash);

        assertViolates("uk_customer_pan", () -> insertCustomer(Ids.newId(), panHash));
    }

    @Test
    void statusIsConstrainedAndVerifiedRequiresATimestamp() {
        String customer = insertCustomer(Ids.newId(), uniqueHash());

        assertViolates("ck_customer_status", () -> jdbc.update("UPDATE customers SET status = 'APPROVED' WHERE id = ?", customer));
        assertViolates("ck_customer_verified", () -> jdbc.update("UPDATE customers SET status = 'KYC_VERIFIED' WHERE id = ?", customer));
        jdbc.update("UPDATE customers SET status = 'KYC_VERIFIED', kyc_verified_at = NOW(3) WHERE id = ?", customer);
    }

    @Test
    void optimisticLockVersionDetectsALostUpdate() {
        String customer = insertCustomer(Ids.newId(), uniqueHash());

        int first = jdbc.update("UPDATE customers SET email = 'a@example.com', version = version + 1 WHERE id = ? AND version = 0", customer);
        int stale = jdbc.update("UPDATE customers SET email = 'b@example.com', version = version + 1 WHERE id = ? AND version = 0", customer);

        assertThat(first).isEqualTo(1);
        assertThat(stale).isZero();   // what Hibernate turns into an OptimisticLockException
    }

    @Test
    void onlyOneActiveAddressPerTypeButHistoryIsKept() {
        String customer = insertCustomer(Ids.newId(), uniqueHash());
        String first = insertAddress(customer, "CURRENT", "SELF_DECLARED", "560001", null);
        insertAddress(customer, "PERMANENT", "SELF_DECLARED", "560001", null);

        assertViolates("uk_address_active_per_type", () -> insertAddress(customer, "CURRENT", "SELF_DECLARED", "110001", null));

        jdbc.update("UPDATE customer_addresses SET is_active = FALSE WHERE id = ?", first);
        insertAddress(customer, "CURRENT", "SELF_DECLARED", "110001", null);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM customer_addresses WHERE customer_id = ? AND address_type = 'CURRENT'",
                Integer.class, customer)).isEqualTo(2);
    }

    @Test
    void kycAddressMustReferenceItsKycRequest() {
        String customer = insertCustomer(Ids.newId(), uniqueHash());

        assertViolates("ck_address_kyc_link", () -> insertAddress(customer, "KYC", "CKYC", "400001", null));
        insertAddress(customer, "KYC", "CKYC", "400001", Ids.newId());
    }

    @Test
    void pincodeMustBeSixDigitsNotStartingWithZero() {
        String customer = insertCustomer(Ids.newId(), uniqueHash());

        assertViolates("ck_address_pincode", () -> insertAddress(customer, "CURRENT", "SELF_DECLARED", "012345", null));
        assertViolates("ck_address_pincode", () -> insertAddress(customer, "CURRENT", "SELF_DECLARED", "56001A", null));
    }

    @Test
    void redeliveredStatusEventIsRejectedByItsEventId() {
        String customer = insertCustomer(Ids.newId(), uniqueHash());
        String eventId = Ids.newId();
        String sql = "INSERT INTO customer_status_history (customer_id, from_status, to_status, changed_by, reason, event_id) VALUES (?, 'REGISTERED', 'KYC_PENDING', 'service:kyc-service', 'KYC_STARTED', ?)";
        jdbc.update(sql, customer, eventId);

        assertViolates("uk_status_history_event", () -> jdbc.update(sql, customer, eventId));
    }

    @Test
    void idempotencyKeyIsUniquePerUserAndOperation() {
        String user = Ids.newId();
        String sql = "INSERT INTO idempotency_records (id, scope, owner_id, idempotency_key, request_hash, expires_at) VALUES (?, 'REGISTER_CUSTOMER', ?, 'key-1', ?, NOW(3) + INTERVAL 1 DAY)";
        jdbc.update(sql, Ids.newId(), user, uniqueHash());

        assertViolates("uk_idempotency", () -> jdbc.update(sql, Ids.newId(), user, uniqueHash()));
        jdbc.update(sql, Ids.newId(), Ids.newId(), uniqueHash());   // same key, another user: fine
    }

    private String insertCustomer(String userId, String panHash) {
        String id = Ids.newId();
        jdbc.update("""
                INSERT INTO customers (id, user_id, full_name, gender, email, dob_enc, pan_enc, pan_hash, pan_masked, mobile_enc, mobile_masked)
                VALUES (?, ?, 'Rahul Kumar Verma', 'MALE', 'rahul@example.com', 'v1:dob', 'v1:pan', ?, 'XXXXX1234X', 'v1:mob', 'XXXXXX3210')""",
                id, userId, panHash);
        return id;
    }

    private String insertAddress(String customerId, String type, String source, String pincode, String kycRequestId) {
        String id = Ids.newId();
        jdbc.update("""
                INSERT INTO customer_addresses (id, customer_id, address_type, source, line1, city, state, pincode, kyc_request_id)
                VALUES (?, ?, ?, ?, '12 MG Road', 'Bengaluru', 'Karnataka', ?, ?)""",
                id, customerId, type, source, pincode, kycRequestId);
        return id;
    }

    private static String uniqueHash() {
        return String.format("%064x", SEQ.incrementAndGet());
    }

    static void assertViolates(String constraint, Runnable statement) {
        assertThatThrownBy(statement::run).isInstanceOf(DataAccessException.class).hasMessageContaining(constraint);
    }
}
