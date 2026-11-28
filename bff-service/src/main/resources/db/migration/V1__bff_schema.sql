-- =====================================================================================
-- bff_db: configuration of the public API. Which downstream service and endpoint serves each
-- public route, with what timeout, under which ordered rules. Adding a public API is
-- a row in routes plus one in route_targets (and rules if needed); no BFF code or deploy.
--
-- Cache coherence: every table here has updated_at maintained by MySQL. The BFF periodically
-- reads a cheap fingerprint (row counts + latest updated_at) and reloads its cached route table
-- when it changes, so even a row inserted by hand with SQL goes live without a restart. Changes
-- made through the admin API also invalidate caches immediately and are written to
-- route_config_audit with the caller's identity.
-- =====================================================================================

-- Internal services the BFF can call. base_url is seeded from environment variables via Flyway
-- placeholders, so no address is hard-coded. audience is the service name used in service tokens.
CREATE TABLE downstream_services (
    code                VARCHAR(40)  NOT NULL,
    base_url            VARCHAR(255) NOT NULL,
    audience            VARCHAR(60)  NOT NULL,
    connect_timeout_ms  INT          NOT NULL DEFAULT 1000,
    default_timeout_ms  INT          NOT NULL DEFAULT 3000,
    enabled             BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at          DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at          DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT pk_downstream_services PRIMARY KEY (code),
    CONSTRAINT ck_downstream_timeouts CHECK (connect_timeout_ms BETWEEN 100 AND 10000
                                             AND default_timeout_ms BETWEEN 100 AND 60000)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- A public endpoint: method + path pattern (Spring PathPattern syntax, e.g. /v1/kyc/status).
-- enabled=false switches a route off without deleting it (clients get 503 ROUTE_DISABLED).
-- priority orders matching when two patterns could both match (lower wins).
-- mode PROXY forwards to one target; AGGREGATE calls several targets in parallel and merges
-- their responses under each target's response_key (e.g. GET /v1/home).
CREATE TABLE routes (
    id            CHAR(36) CHARACTER SET ascii NOT NULL,
    route_key     VARCHAR(80)  NOT NULL,                       -- stable name used in logs, metrics, rate-limit keys
    http_method   VARCHAR(10)  NOT NULL,
    path_pattern  VARCHAR(200) NOT NULL,
    mode          VARCHAR(20)  NOT NULL DEFAULT 'PROXY',
    timeout_ms    INT          NOT NULL DEFAULT 3000,          -- end-to-end budget for the route
    priority      INT          NOT NULL DEFAULT 100,
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    description   VARCHAR(255) NULL,
    created_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    version       BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_routes PRIMARY KEY (id),
    CONSTRAINT uk_route_key UNIQUE (route_key),
    CONSTRAINT uk_route_endpoint UNIQUE (http_method, path_pattern),
    CONSTRAINT ck_route_method CHECK (http_method IN ('GET', 'POST', 'PUT', 'PATCH', 'DELETE')),
    CONSTRAINT ck_route_mode CHECK (mode IN ('PROXY', 'AGGREGATE')),
    CONSTRAINT ck_route_timeout CHECK (timeout_ms BETWEEN 100 AND 60000),
    CONSTRAINT ck_route_path CHECK (path_pattern LIKE '/%')
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Where a route goes. path_template may use resolved context variables such as {customerId}
-- and {userId}; these always come from the verified token, never from the client, so one
-- customer can never address another customer's data through the BFF.
-- injected_fields is merged into the forwarded JSON body, overriding client values
-- (e.g. {"authType": "MOBILE_OTP"} for the OTP routes).
-- retry_attempts is honoured only for GET targets: the engine never retries a non-idempotent call.
CREATE TABLE route_targets (
    id               CHAR(36) CHARACTER SET ascii NOT NULL,
    route_id         CHAR(36) CHARACTER SET ascii NOT NULL,
    target_order     INT          NOT NULL DEFAULT 1,
    service_code     VARCHAR(40)  NOT NULL,
    http_method      VARCHAR(10)  NOT NULL,
    path_template    VARCHAR(255) NOT NULL,
    response_key     VARCHAR(60)  NULL,                       -- key in the merged body (AGGREGATE only)
    required         BOOLEAN      NOT NULL DEFAULT TRUE,      -- AGGREGATE: optional parts may fail
    timeout_ms       INT          NULL,                       -- overrides the service default
    retry_attempts   INT          NOT NULL DEFAULT 0,
    forward_body     BOOLEAN      NOT NULL DEFAULT TRUE,
    forward_query    BOOLEAN      NOT NULL DEFAULT TRUE,
    injected_fields  JSON         NULL,
    created_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT pk_route_targets PRIMARY KEY (id),
    CONSTRAINT fk_target_route FOREIGN KEY (route_id) REFERENCES routes (id) ON DELETE CASCADE,
    CONSTRAINT fk_target_service FOREIGN KEY (service_code) REFERENCES downstream_services (code),
    CONSTRAINT uk_target_order UNIQUE (route_id, target_order),
    CONSTRAINT ck_target_method CHECK (http_method IN ('GET', 'POST', 'PUT', 'PATCH', 'DELETE')),
    CONSTRAINT ck_target_retry CHECK (retry_attempts BETWEEN 0 AND 3 AND (retry_attempts = 0 OR http_method = 'GET')),
    CONSTRAINT ck_target_path CHECK (path_template LIKE '/%'),
    CONSTRAINT ck_target_injected CHECK (injected_fields IS NULL OR JSON_TYPE(injected_fields) = 'OBJECT')
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Rules evaluated for a route, in execution_order. PRE rules run before forwarding and may
-- reject the request (AUTH_REQUIRED, CUSTOMER_STATUS_IN, RATE_LIMIT); POST rules run after a
-- successful downstream response (e.g. EVICT_CUSTOMER_CONTEXT after registration). params is
-- the rule's own configuration, validated against the rule type when the route table loads; a
-- route with an invalid rule is taken out of service rather than served without the rule.
-- rule_type has no CHECK: a new rule type is a new RouteRule bean, not a schema change.
CREATE TABLE route_rules (
    id               CHAR(36) CHARACTER SET ascii NOT NULL,
    route_id         CHAR(36) CHARACTER SET ascii NOT NULL,
    rule_type        VARCHAR(40)  NOT NULL,
    phase            VARCHAR(10)  NOT NULL DEFAULT 'PRE',
    execution_order  INT          NOT NULL,
    params           JSON         NOT NULL,
    enabled          BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT pk_route_rules PRIMARY KEY (id),
    CONSTRAINT fk_rule_route FOREIGN KEY (route_id) REFERENCES routes (id) ON DELETE CASCADE,
    CONSTRAINT uk_rule_order UNIQUE (route_id, phase, execution_order),
    CONSTRAINT ck_rule_phase CHECK (phase IN ('PRE', 'POST')),
    CONSTRAINT ck_rule_params CHECK (JSON_TYPE(params) = 'OBJECT')
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Translation of downstream error codes into public ones. Lookup order: exact (service, code),
-- then ('*', code); unmapped codes pass through unchanged. Used, for example, to make sure an
-- internal service-authentication failure never reaches the client as a 401 (which the app
-- would read as "your session expired").
CREATE TABLE error_mappings (
    id               CHAR(36) CHARACTER SET ascii NOT NULL,
    service_code     VARCHAR(40)  NOT NULL DEFAULT '*',
    downstream_code  VARCHAR(60)  NOT NULL,
    public_code      VARCHAR(60)  NOT NULL,
    http_status      INT          NOT NULL,
    public_message   VARCHAR(255) NULL,                       -- NULL keeps the downstream message
    created_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT pk_error_mappings PRIMARY KEY (id),
    CONSTRAINT uk_error_mapping UNIQUE (service_code, downstream_code),
    CONSTRAINT ck_error_status CHECK (http_status BETWEEN 400 AND 599)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Who changed which piece of routing configuration, when, and what it looked like before and
-- after. Written by the admin API in the same transaction as the change. Append-only.
CREATE TABLE route_config_audit (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    entity_type   VARCHAR(40)  NOT NULL,                      -- ROUTE, ROUTE_TARGET, ROUTE_RULE, ERROR_MAPPING, CACHE
    entity_id     VARCHAR(60)  NULL,
    action        VARCHAR(20)  NOT NULL,                      -- CREATE, UPDATE, ENABLE, DISABLE, DELETE, REFRESH
    before_state  JSON         NULL,
    after_state   JSON         NULL,
    changed_by    VARCHAR(60)  NOT NULL,                      -- authenticated admin caller
    request_id    VARCHAR(64)  NULL,
    changed_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT pk_route_config_audit PRIMARY KEY (id),
    INDEX idx_config_audit_entity (entity_type, entity_id, changed_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
