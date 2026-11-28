-- =====================================================================================
-- auth_db: identities, credentials, OTP challenges, sessions, refresh tokens, audit.
--
-- Extensibility rule: adding an authentication method (email OTP, MPIN, biometric, SSO,
-- Aadhaar OTP) is a new row in auth_method_config plus a new AuthMethod bean. No table in
-- this file changes. That is why auth_type / identity_type columns are VARCHAR without CHECK
-- constraints, while purely internal state machines (challenge status, user status) do have them.
--
-- Conventions: ids are UUIDv7 in CHAR(36) ascii; times are DATETIME(3) in UTC; sensitive
-- values are stored encrypted (<keyId>:<base64>) next to an HMAC blind index for lookups.
-- =====================================================================================

-- A person who has authenticated at least once. Deliberately thin: everything about *how*
-- they authenticate lives in identities and credentials.
CREATE TABLE users (
    id          CHAR(36) CHARACTER SET ascii NOT NULL,
    status      VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    version     BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_users PRIMARY KEY (id),
    CONSTRAINT ck_users_status CHECK (status IN ('ACTIVE', 'LOCKED', 'DISABLED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Configuration for each authentication method, held as data. "params" carries the method's
-- own settings (OTP length, expiry, attempt limits, cooldown, lockout policy), so tuning a
-- method or adding one needs no code change to this table.
CREATE TABLE auth_method_config (
    auth_type      VARCHAR(40)  NOT NULL,
    identity_type  VARCHAR(40)  NOT NULL,
    enabled        BOOLEAN      NOT NULL DEFAULT FALSE,
    params         JSON         NOT NULL,
    description    VARCHAR(255) NULL,
    created_at     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT pk_auth_method_config PRIMARY KEY (auth_type),
    CONSTRAINT ck_auth_method_params CHECK (JSON_TYPE(params) = 'OBJECT')
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Something a user is known by: a mobile number now; an email, an OIDC subject or an Aadhaar
-- reference later. Each (type, value) belongs to exactly one user, enforced by uk_identity_value
-- on the blind index, because the raw value is stored encrypted.
CREATE TABLE auth_identities (
    id             CHAR(36) CHARACTER SET ascii NOT NULL,
    user_id        CHAR(36) CHARACTER SET ascii NOT NULL,
    identity_type  VARCHAR(40)  NOT NULL,
    value_hash     CHAR(64) CHARACTER SET ascii NOT NULL,   -- HMAC-SHA256 blind index of the value
    value_enc      VARCHAR(512) NOT NULL,                     -- AES-256-GCM ciphertext of the value
    value_masked   VARCHAR(64)  NOT NULL,                     -- e.g. XXXXXX3210, safe to display/log
    status         VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    verified_at    DATETIME(3)  NULL,
    created_at     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    version        BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_auth_identities PRIMARY KEY (id),
    CONSTRAINT uk_identity_value UNIQUE (identity_type, value_hash),
    CONSTRAINT fk_identity_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT ck_identity_status CHECK (status IN ('ACTIVE', 'REVOKED')),
    INDEX idx_identity_user (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Long-lived secrets a user sets up: an MPIN or password hash, a biometric device public key,
-- a linked SSO account. Unused by mobile OTP (whose secret is per-challenge) but present so
-- those methods arrive without schema changes. credential_key separates several credentials of
-- the same type (e.g. one biometric key per device); 'default' when there is only one.
CREATE TABLE auth_credentials (
    id              CHAR(36) CHARACTER SET ascii NOT NULL,
    user_id         CHAR(36) CHARACTER SET ascii NOT NULL,
    identity_id     CHAR(36) CHARACTER SET ascii NULL,
    auth_type       VARCHAR(40)  NOT NULL,
    credential_key  VARCHAR(100) NOT NULL DEFAULT 'default',
    secret_hash     VARCHAR(255) NULL,                         -- argon2/bcrypt for MPIN/password
    attributes      JSON         NULL,                         -- method-specific: public key, algorithm, ...
    status          VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    failed_attempts INT          NOT NULL DEFAULT 0,
    last_used_at    DATETIME(3)  NULL,
    created_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_auth_credentials PRIMARY KEY (id),
    CONSTRAINT uk_credential UNIQUE (user_id, auth_type, credential_key),
    CONSTRAINT fk_credential_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_credential_identity FOREIGN KEY (identity_id) REFERENCES auth_identities (id),
    CONSTRAINT ck_credential_status CHECK (status IN ('ACTIVE', 'REVOKED', 'LOCKED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- One authentication attempt in progress: for OTP, the hashed code, its expiry and how many
-- wrong guesses remain. identity_hash (not user_id) is the key, because the first OTP for a new
-- mobile is sent before any user exists. The OTP itself is never stored, only an HMAC of it.
CREATE TABLE auth_challenges (
    id                  CHAR(36) CHARACTER SET ascii NOT NULL,
    auth_type           VARCHAR(40)  NOT NULL,
    identity_type       VARCHAR(40)  NOT NULL,
    identity_hash       CHAR(64) CHARACTER SET ascii NOT NULL,
    user_id             CHAR(36) CHARACTER SET ascii NULL,      -- set when the identity already exists
    secret_hash         CHAR(64) CHARACTER SET ascii NOT NULL,  -- HMAC-SHA256(pepper, challengeId || otp)
    status              VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    attempt_count       INT          NOT NULL DEFAULT 0,
    max_attempts        INT          NOT NULL,
    expires_at          DATETIME(3)  NOT NULL,
    verified_at         DATETIME(3)  NULL,
    delivery_reference  VARCHAR(100) NULL,                      -- provider message id
    client_ip           VARCHAR(45)  NULL,
    device_id           VARCHAR(100) NULL,
    created_at          DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at          DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    version             BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_auth_challenges PRIMARY KEY (id),
    CONSTRAINT ck_challenge_status CHECK (status IN ('PENDING', 'VERIFIED', 'EXPIRED', 'EXHAUSTED', 'SUPERSEDED')),
    CONSTRAINT ck_challenge_attempts CHECK (attempt_count >= 0 AND attempt_count <= max_attempts),
    -- latest pending challenge for an identity; also lockout window counts
    INDEX idx_challenge_identity (identity_hash, auth_type, status, created_at),
    INDEX idx_challenge_expiry (status, expires_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Durable lockout state per identity and method. Redis holds the hot counters; this row is the
-- source of truth that survives a Redis flush or restart.
CREATE TABLE identity_lockouts (
    identity_hash      CHAR(64) CHARACTER SET ascii NOT NULL,
    auth_type          VARCHAR(40)  NOT NULL,
    failure_count      INT          NOT NULL DEFAULT 0,
    window_started_at  DATETIME(3)  NOT NULL,
    locked_until       DATETIME(3)  NULL,
    last_failure_at    DATETIME(3)  NULL,
    updated_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    version            BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_identity_lockouts PRIMARY KEY (identity_hash, auth_type)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- A signed-in device. A user may hold many at once; each can be revoked on its own (logout)
-- without touching the others.
CREATE TABLE sessions (
    id             CHAR(36) CHARACTER SET ascii NOT NULL,
    user_id        CHAR(36) CHARACTER SET ascii NOT NULL,
    identity_id    CHAR(36) CHARACTER SET ascii NOT NULL,
    auth_type      VARCHAR(40)  NOT NULL,
    device_id      VARCHAR(100) NULL,
    client_ip      VARCHAR(45)  NULL,
    user_agent     VARCHAR(255) NULL,
    created_at     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    last_seen_at   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    expires_at     DATETIME(3)  NOT NULL,                         -- absolute session lifetime
    revoked_at     DATETIME(3)  NULL,
    revoke_reason  VARCHAR(40)  NULL,                             -- LOGOUT, LOGOUT_ALL, TOKEN_REUSE, LOCKOUT, ADMIN
    version        BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_sessions PRIMARY KEY (id),
    CONSTRAINT fk_session_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_session_identity FOREIGN KEY (identity_id) REFERENCES auth_identities (id),
    INDEX idx_session_user_active (user_id, revoked_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Refresh tokens, rotated on every use. Only a SHA-256 of the 256-bit random token is stored.
-- replaced_by_id chains the rotations; presenting a token that was already rotated means it
-- leaked, and the whole session is revoked.
CREATE TABLE refresh_tokens (
    id              CHAR(36) CHARACTER SET ascii NOT NULL,
    session_id      CHAR(36) CHARACTER SET ascii NOT NULL,
    token_hash      CHAR(64) CHARACTER SET ascii NOT NULL,
    issued_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    expires_at      DATETIME(3)  NOT NULL,
    rotated_at      DATETIME(3)  NULL,
    replaced_by_id  CHAR(36) CHARACTER SET ascii NULL,
    revoked_at      DATETIME(3)  NULL,
    revoke_reason   VARCHAR(40)  NULL,
    CONSTRAINT pk_refresh_tokens PRIMARY KEY (id),
    CONSTRAINT uk_refresh_token_hash UNIQUE (token_hash),
    CONSTRAINT fk_refresh_session FOREIGN KEY (session_id) REFERENCES sessions (id),
    INDEX idx_refresh_session (session_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Append-only security log: OTP sent, failed verifications, exhausted challenges, lockouts,
-- logins, refreshes, token reuse, logouts. Holds hashes and masked values only, never an OTP,
-- token or raw mobile. No foreign keys, so audit rows outlive anything they refer to.
CREATE TABLE auth_audit_events (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    event_type     VARCHAR(40)  NOT NULL,
    auth_type      VARCHAR(40)  NULL,
    user_id        CHAR(36) CHARACTER SET ascii NULL,
    identity_hash  CHAR(64) CHARACTER SET ascii NULL,
    session_id     CHAR(36) CHARACTER SET ascii NULL,
    challenge_id   CHAR(36) CHARACTER SET ascii NULL,
    reason_code    VARCHAR(60)  NULL,
    client_ip      VARCHAR(45)  NULL,
    request_id     VARCHAR(64)  NULL,
    created_at     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT pk_auth_audit_events PRIMARY KEY (id),
    INDEX idx_audit_identity (identity_hash, created_at),
    INDEX idx_audit_user (user_id, created_at),
    INDEX idx_audit_type (event_type, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
