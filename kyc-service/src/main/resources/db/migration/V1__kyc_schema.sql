-- =====================================================================================
-- kyc_db: a KYC platform where CKYC is the first of many verification types.
--
-- Extensibility rule: adding OKYC, DigiLocker, Video KYC, PAN verification or Aadhaar offline
-- XML is new rows (kyc_types, kyc_type_configs) plus a new workflow bean. Steps, provider
-- exchanges, results, match scores and documents are generic; anything type-specific goes in
-- JSON or encrypted payloads, never in new columns.
--
-- PII from providers (names, dates of birth, addresses, CKYC numbers) is stored only encrypted.
-- =====================================================================================

-- Catalogue of verification types the platform knows about.
CREATE TABLE kyc_types (
    code          VARCHAR(40)  NOT NULL,
    display_name  VARCHAR(100) NOT NULL,
    description   VARCHAR(255) NULL,
    enabled       BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT pk_kyc_types PRIMARY KEY (code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Per-type (and optionally per-lender) configuration as data: which provider to call, match
-- thresholds, retry policy. partner_code 'DEFAULT' applies unless a lender has its own row,
-- which is how a KYC type can be switched per partner without a deploy. Old versions are kept
-- inactive; each request records the config it ran with.
CREATE TABLE kyc_type_configs (
    id              CHAR(36) CHARACTER SET ascii NOT NULL,
    kyc_type        VARCHAR(40)  NOT NULL,
    partner_code    VARCHAR(40)  NOT NULL DEFAULT 'DEFAULT',
    provider_code   VARCHAR(40)  NOT NULL,
    params          JSON         NOT NULL,
    config_version  INT          NOT NULL DEFAULT 1,
    active          BOOLEAN      NOT NULL DEFAULT TRUE,
    active_slot     VARCHAR(81)  GENERATED ALWAYS AS (IF(active, CONCAT(kyc_type, '/', partner_code), NULL)) STORED,
    created_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT pk_kyc_type_configs PRIMARY KEY (id),
    CONSTRAINT fk_config_type FOREIGN KEY (kyc_type) REFERENCES kyc_types (code),
    CONSTRAINT uk_config_version UNIQUE (kyc_type, partner_code, config_version),
    CONSTRAINT uk_config_one_active UNIQUE (active_slot),        -- one active config per type and partner
    CONSTRAINT ck_config_params CHECK (JSON_TYPE(params) = 'OBJECT')
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- One verification attempt. A customer can have many (retry after rejection, a different type
-- later). The row doubles as the durable job for the async worker: next_run_at and the lease
-- columns (locked_by / locked_until) let several instances claim work with SKIP LOCKED and
-- recover jobs abandoned by a crashed instance.
CREATE TABLE kyc_requests (
    id                    CHAR(36) CHARACTER SET ascii NOT NULL,
    customer_id           CHAR(36) CHARACTER SET ascii NOT NULL,   -- Customer Service id (no FK: other service)
    kyc_type              VARCHAR(40)  NOT NULL,
    partner_code          VARCHAR(40)  NOT NULL DEFAULT 'DEFAULT',
    attempt_no            INT          NOT NULL,                     -- 1, 2, ... per customer and type
    config_id             CHAR(36) CHARACTER SET ascii NOT NULL,    -- exact configuration used
    provider_code         VARCHAR(40)  NOT NULL,
    status                VARCHAR(20)  NOT NULL DEFAULT 'IN_PROGRESS',
    decision_reason       VARCHAR(60)  NULL,                         -- e.g. NAME_MISMATCH, CKYC_NOT_FOUND, REGISTRY_TIMEOUT
    -- generated: equals customer_id only while the attempt is running, so the UNIQUE index below
    -- allows at most one in-flight attempt per customer, enforced by the database
    active_customer_id    CHAR(36) CHARACTER SET ascii GENERATED ALWAYS AS (IF(status = 'IN_PROGRESS', customer_id, NULL)) STORED,
    next_run_at           DATETIME(3)  NULL,
    run_attempts          INT          NOT NULL DEFAULT 0,
    locked_by             VARCHAR(64)  NULL,
    locked_until          DATETIME(3)  NULL,
    requested_by          VARCHAR(60)  NOT NULL,                     -- e.g. customer:<id> via bff
    request_id            VARCHAR(64)  NULL,                         -- correlation id of the initiate call
    started_at            DATETIME(3)  NULL,
    completed_at          DATETIME(3)  NULL,
    customer_notified_at  DATETIME(3)  NULL,                         -- outcome delivered to Customer Service
    created_at            DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at            DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    version               BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_kyc_requests PRIMARY KEY (id),
    CONSTRAINT fk_request_type FOREIGN KEY (kyc_type) REFERENCES kyc_types (code),
    CONSTRAINT fk_request_config FOREIGN KEY (config_id) REFERENCES kyc_type_configs (id),
    CONSTRAINT uk_request_attempt UNIQUE (customer_id, kyc_type, attempt_no),
    CONSTRAINT uk_request_one_in_flight UNIQUE (active_customer_id),
    CONSTRAINT ck_request_status CHECK (status IN ('IN_PROGRESS', 'VERIFIED', 'REJECTED', 'FAILED')),
    CONSTRAINT ck_request_terminal CHECK (status = 'IN_PROGRESS' OR completed_at IS NOT NULL),
    INDEX idx_request_due (status, next_run_at),              -- worker: due jobs
    INDEX idx_request_customer (customer_id, created_at)      -- history and latest attempt
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Each step of an attempt (for CKYC: SEARCH, DOWNLOAD, MATCH, DECIDE) with timing, retry count
-- and failure reason, so a slow or failing step is visible per request. Step names are data,
-- so other KYC types bring their own steps (e.g. OKYC: SEND_OTP, VERIFY_OTP, PARSE_XML).
CREATE TABLE kyc_request_steps (
    id             CHAR(36) CHARACTER SET ascii NOT NULL,
    request_id     CHAR(36) CHARACTER SET ascii NOT NULL,
    step_name      VARCHAR(40)  NOT NULL,
    seq            INT          NOT NULL,
    status         VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    attempts       INT          NOT NULL DEFAULT 0,
    started_at     DATETIME(3)  NULL,
    finished_at    DATETIME(3)  NULL,
    duration_ms    INT          NULL,
    error_code     VARCHAR(60)  NULL,
    error_message  VARCHAR(255) NULL,                           -- never contains PII
    CONSTRAINT pk_kyc_request_steps PRIMARY KEY (id),
    CONSTRAINT fk_step_request FOREIGN KEY (request_id) REFERENCES kyc_requests (id),
    CONSTRAINT uk_step_seq UNIQUE (request_id, seq),
    CONSTRAINT ck_step_status CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED', 'SKIPPED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Regulatory audit trail: every request sent to and response received from a provider,
-- including each retry. Payloads are encrypted; masked_summary keeps a PII-free view
-- (operation, masked PAN, outcome) that can be read without decryption.
CREATE TABLE kyc_provider_exchanges (
    id                  CHAR(36) CHARACTER SET ascii NOT NULL,
    request_id          CHAR(36) CHARACTER SET ascii NOT NULL,
    step_id             CHAR(36) CHARACTER SET ascii NULL,
    provider_code       VARCHAR(40)  NOT NULL,
    operation           VARCHAR(40)  NOT NULL,                  -- e.g. CKYC_SEARCH, CKYC_DOWNLOAD
    attempt_no          INT          NOT NULL DEFAULT 1,
    request_enc         MEDIUMTEXT   NOT NULL,
    response_enc        MEDIUMTEXT   NULL,                      -- NULL on timeout / connection failure
    masked_summary      JSON         NULL,
    http_status         INT          NULL,
    outcome             VARCHAR(30)  NOT NULL,                  -- SUCCESS, NOT_FOUND, TIMEOUT, ERROR, CIRCUIT_OPEN
    latency_ms          INT          NULL,
    provider_reference  VARCHAR(100) NULL,
    created_at          DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT pk_kyc_provider_exchanges PRIMARY KEY (id),
    CONSTRAINT fk_exchange_request FOREIGN KEY (request_id) REFERENCES kyc_requests (id),
    CONSTRAINT fk_exchange_step FOREIGN KEY (step_id) REFERENCES kyc_request_steps (id),
    INDEX idx_exchange_request (request_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- The outcome of an attempt: the provider's reference (the 14-digit CKYC number for CKYC) and
-- the identity data it returned, both encrypted. Type-specific fields live inside the
-- encrypted JSON document, so new types need no columns.
CREATE TABLE kyc_results (
    request_id                CHAR(36) CHARACTER SET ascii NOT NULL,
    kyc_type                  VARCHAR(40)  NOT NULL,
    decision                  VARCHAR(20)  NOT NULL,
    reference_number_enc      VARCHAR(255) NULL,
    reference_number_masked   VARCHAR(32)  NULL,
    extracted_data_enc        MEDIUMTEXT   NULL,                -- name, dob, gender, addresses, photo ref
    created_at                DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT pk_kyc_results PRIMARY KEY (request_id),
    CONSTRAINT fk_result_request FOREIGN KEY (request_id) REFERENCES kyc_requests (id),
    CONSTRAINT ck_result_decision CHECK (decision IN ('VERIFIED', 'REJECTED', 'FAILED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- One row per compared attribute (NAME, DOB, GENDER, FACE later), with the score, the threshold
-- in force and the verdict, so every decision can be explained after the fact.
CREATE TABLE kyc_match_results (
    id          CHAR(36) CHARACTER SET ascii NOT NULL,
    request_id  CHAR(36) CHARACTER SET ascii NOT NULL,
    attribute   VARCHAR(40)  NOT NULL,
    algorithm   VARCHAR(60)  NOT NULL,                          -- e.g. JARO_WINKLER_TOKEN_SET, EXACT
    score       DECIMAL(5, 4) NOT NULL,
    threshold   DECIMAL(5, 4) NULL,
    passed      BOOLEAN      NOT NULL,
    details     JSON         NULL,                              -- component scores, never raw values
    created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT pk_kyc_match_results PRIMARY KEY (id),
    CONSTRAINT fk_match_request FOREIGN KEY (request_id) REFERENCES kyc_requests (id),
    CONSTRAINT uk_match_attribute UNIQUE (request_id, attribute),
    CONSTRAINT ck_match_score CHECK (score BETWEEN 0 AND 1 AND (threshold IS NULL OR threshold BETWEEN 0 AND 1))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Documents collected during verification: the CKYC photo reference now; Aadhaar XML,
-- DigiLocker files or Video KYC recordings later. Only a reference to the stored object and
-- its checksum live here, not the content.
CREATE TABLE kyc_documents (
    id              CHAR(36) CHARACTER SET ascii NOT NULL,
    request_id      CHAR(36) CHARACTER SET ascii NOT NULL,
    doc_type        VARCHAR(40)  NOT NULL,                      -- PHOTO, AADHAAR_XML, VIDEO, ...
    storage_ref     VARCHAR(255) NOT NULL,
    content_sha256  CHAR(64) CHARACTER SET ascii NULL,
    mime_type       VARCHAR(100) NULL,
    metadata        JSON         NULL,
    created_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT pk_kyc_documents PRIMARY KEY (id),
    CONSTRAINT fk_document_request FOREIGN KEY (request_id) REFERENCES kyc_requests (id),
    INDEX idx_document_request (request_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Read model: each customer's latest attempt and current effective result, updated in the same
-- transaction as every decision. "Effective" ignores technical failures: a FAILED attempt after
-- a VERIFIED one does not un-verify the customer.
CREATE TABLE kyc_customer_status (
    customer_id           CHAR(36) CHARACTER SET ascii NOT NULL,
    latest_request_id     CHAR(36) CHARACTER SET ascii NOT NULL,
    latest_status         VARCHAR(20)  NOT NULL,
    effective_request_id  CHAR(36) CHARACTER SET ascii NULL,
    effective_status      VARCHAR(20)  NULL,                    -- VERIFIED or REJECTED once decided
    verified_at           DATETIME(3)  NULL,
    updated_at            DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    version               BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_kyc_customer_status PRIMARY KEY (customer_id),
    CONSTRAINT fk_status_latest FOREIGN KEY (latest_request_id) REFERENCES kyc_requests (id),
    CONSTRAINT fk_status_effective FOREIGN KEY (effective_request_id) REFERENCES kyc_requests (id),
    CONSTRAINT ck_status_effective CHECK (effective_status IS NULL OR effective_status IN ('VERIFIED', 'REJECTED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Transactional outbox. A KYC decision and the event telling Customer Service about it are
-- committed together, then a relay delivers events in id order per customer, retrying with
-- backoff until acknowledged. The payload carries the KYC address, so it is encrypted.
CREATE TABLE outbox_events (
    id               BIGINT       NOT NULL AUTO_INCREMENT,      -- delivery order
    event_id         CHAR(36) CHARACTER SET ascii NOT NULL,     -- idempotency key for the consumer
    aggregate_type   VARCHAR(40)  NOT NULL,                     -- CUSTOMER
    aggregate_id     CHAR(36) CHARACTER SET ascii NOT NULL,     -- customer id: ordering key
    event_type       VARCHAR(60)  NOT NULL,                     -- KYC_STARTED, KYC_VERIFIED, KYC_REJECTED, KYC_FAILED
    payload_enc      MEDIUMTEXT   NOT NULL,
    status           VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    attempts         INT          NOT NULL DEFAULT 0,
    next_attempt_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    last_error       VARCHAR(255) NULL,
    request_id       VARCHAR(64)  NULL,
    created_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    published_at     DATETIME(3)  NULL,
    CONSTRAINT pk_outbox_events PRIMARY KEY (id),
    CONSTRAINT uk_outbox_event UNIQUE (event_id),
    CONSTRAINT ck_outbox_status CHECK (status IN ('PENDING', 'PUBLISHED', 'DEAD')),
    INDEX idx_outbox_due (status, next_attempt_at),
    INDEX idx_outbox_aggregate (aggregate_id, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
