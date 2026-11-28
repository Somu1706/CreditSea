-- =====================================================================================
-- customer_db: borrower profile, addresses, lifecycle status history, idempotency.
--
-- PAN and date of birth are stored only as AES-256-GCM ciphertext. PAN uniqueness across
-- customers is enforced on pan_hash, an HMAC-SHA256 blind index, because ciphertexts of equal
-- PANs differ. The mobile number is copied from Auth's verified identity, never from client input.
-- =====================================================================================

-- One row per borrower, exactly one per Auth user (uk_customer_user). "version" gives
-- optimistic locking: two concurrent updates cannot silently overwrite each other; the second
-- fails and the client re-reads (exposed as ETag / If-Match).
CREATE TABLE customers (
    id               CHAR(36) CHARACTER SET ascii NOT NULL,
    user_id          CHAR(36) CHARACTER SET ascii NOT NULL,   -- Auth Service user, the cross-service link
    full_name        VARCHAR(150) NOT NULL,
    gender           VARCHAR(20)  NOT NULL,
    email            VARCHAR(254) NOT NULL,
    dob_enc          VARCHAR(255) NOT NULL,                     -- encrypted ISO date
    pan_enc          VARCHAR(255) NOT NULL,                     -- encrypted PAN
    pan_hash         CHAR(64) CHARACTER SET ascii NOT NULL,     -- blind index: uniqueness and lookup
    pan_masked       CHAR(10)     NOT NULL,                     -- XXXXX1234X, so reads never decrypt
    mobile_enc       VARCHAR(255) NOT NULL,                     -- encrypted verified mobile
    mobile_masked    VARCHAR(16)  NOT NULL,
    status           VARCHAR(20)  NOT NULL DEFAULT 'REGISTERED',
    kyc_verified_at  DATETIME(3)  NULL,
    kyc_request_id   CHAR(36) CHARACTER SET ascii NULL,         -- KYC attempt that verified the customer
    created_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    version          BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_customers PRIMARY KEY (id),
    CONSTRAINT uk_customer_user UNIQUE (user_id),
    CONSTRAINT uk_customer_pan UNIQUE (pan_hash),
    CONSTRAINT ck_customer_status CHECK (status IN ('REGISTERED', 'KYC_PENDING', 'KYC_VERIFIED', 'KYC_REJECTED')),
    CONSTRAINT ck_customer_gender CHECK (gender IN ('MALE', 'FEMALE', 'TRANSGENDER', 'OTHER')),
    CONSTRAINT ck_customer_verified CHECK (status <> 'KYC_VERIFIED' OR kyc_verified_at IS NOT NULL),
    INDEX idx_customer_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Any number of addresses per customer, each with a type (CURRENT, PERMANENT, KYC) and a
-- source (SELF_DECLARED, CKYC, ...). Old addresses are deactivated, not deleted, so the history
-- stays. The generated column active_address_type is NULL for inactive rows, which lets a
-- UNIQUE index allow exactly one *active* address per type while keeping any number of old ones.
CREATE TABLE customer_addresses (
    id                   CHAR(36) CHARACTER SET ascii NOT NULL,
    customer_id          CHAR(36) CHARACTER SET ascii NOT NULL,
    address_type         VARCHAR(20)  NOT NULL,
    source               VARCHAR(30)  NOT NULL,
    line1                VARCHAR(200) NOT NULL,
    line2                VARCHAR(200) NULL,
    city                 VARCHAR(100) NOT NULL,
    district             VARCHAR(100) NULL,
    state                VARCHAR(100) NOT NULL,
    pincode              CHAR(6)      NOT NULL,
    country              CHAR(2)      NOT NULL DEFAULT 'IN',
    kyc_request_id       CHAR(36) CHARACTER SET ascii NULL,     -- set when source is a KYC provider
    is_active            BOOLEAN      NOT NULL DEFAULT TRUE,
    active_address_type  VARCHAR(20)  GENERATED ALWAYS AS (IF(is_active, address_type, NULL)) STORED,
    created_at           DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at           DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    version              BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_customer_addresses PRIMARY KEY (id),
    CONSTRAINT fk_address_customer FOREIGN KEY (customer_id) REFERENCES customers (id),
    CONSTRAINT uk_address_active_per_type UNIQUE (customer_id, active_address_type),
    CONSTRAINT ck_address_pincode CHECK (REGEXP_LIKE(pincode, '^[1-9][0-9]{5}$')),
    CONSTRAINT ck_address_kyc_link CHECK (address_type <> 'KYC' OR kyc_request_id IS NOT NULL)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Every status change: from, to, who, why, when, and the KYC request behind it. Append-only.
-- event_id is the KYC outbox event that caused the change; its UNIQUE index makes redelivery of
-- the same event a no-op, which is what makes at-least-once delivery from KYC safe.
CREATE TABLE customer_status_history (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    customer_id   CHAR(36) CHARACTER SET ascii NOT NULL,
    from_status   VARCHAR(20)  NULL,                          -- NULL for the initial REGISTERED
    to_status     VARCHAR(20)  NOT NULL,
    changed_by    VARCHAR(60)  NOT NULL,                      -- e.g. customer:<userId>, service:kyc-service
    reason        VARCHAR(100) NOT NULL,                      -- e.g. REGISTERED, KYC_STARTED, CKYC_VERIFIED, NAME_MISMATCH
    reference_id  CHAR(36) CHARACTER SET ascii NULL,          -- KYC request id
    event_id      CHAR(36) CHARACTER SET ascii NULL,          -- source event, for idempotent delivery
    request_id    VARCHAR(64)  NULL,                          -- correlation id
    changed_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT pk_customer_status_history PRIMARY KEY (id),
    CONSTRAINT fk_status_history_customer FOREIGN KEY (customer_id) REFERENCES customers (id),
    CONSTRAINT uk_status_history_event UNIQUE (event_id),
    INDEX idx_status_history_customer (customer_id, changed_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Idempotency-Key support. The first request with a key stores a hash of its body and,
-- when done, its response; a retry with the same key and body replays that response, and the
-- same key with a different body is rejected. The stored response is encrypted (it contains
-- profile data). Rows expire after 24 hours.
CREATE TABLE idempotency_records (
    id                  CHAR(36) CHARACTER SET ascii NOT NULL,
    scope               VARCHAR(40)  NOT NULL,                 -- operation, e.g. REGISTER_CUSTOMER
    owner_id            CHAR(36) CHARACTER SET ascii NOT NULL, -- Auth user id: keys are per user
    idempotency_key     VARCHAR(100) NOT NULL,
    request_hash        CHAR(64) CHARACTER SET ascii NOT NULL,
    status              VARCHAR(20)  NOT NULL DEFAULT 'IN_PROGRESS',
    response_status     INT          NULL,
    response_body_enc   MEDIUMTEXT   NULL,
    created_at          DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    expires_at          DATETIME(3)  NOT NULL,
    CONSTRAINT pk_idempotency_records PRIMARY KEY (id),
    CONSTRAINT uk_idempotency UNIQUE (scope, owner_id, idempotency_key),
    CONSTRAINT ck_idempotency_status CHECK (status IN ('IN_PROGRESS', 'COMPLETED')),
    INDEX idx_idempotency_expiry (expires_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
