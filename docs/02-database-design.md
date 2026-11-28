# CreditSea Lending Platform — Phase 3: Database Design

> Four schemas on one MySQL 8.4 instance, one per service: `auth_db`, `customer_db`, `kyc_db`, `bff_db`.
> **Source of truth:** the Flyway migrations in `<service>/src/main/resources/db/migration`.
> **DDL as MySQL sees it:** `docs/ddl/<schema>.sql`, exported from a live database after migrating.
> **ER diagrams below** are generated from MySQL's own metadata (`information_schema`), not drawn by hand, so they match the schema exactly.

---

## 1. Principles

| Principle | How it shows up |
|---|---|
| **Database per service, enforced** | Each service connects as its own MySQL user with privileges on its own schema only. Cross-schema reads fail with `access denied` (verified on the running stack). There are no cross-schema foreign keys: `customer_id` in `kyc_db` and `user_id` in `customer_db` are *logical* references, validated through internal APIs. |
| **Extensible by rows, not DDL** | Values that grow with the product (`auth_type`, `identity_type`, `kyc_type`, `rule_type`, `step_name`, `doc_type`) are `VARCHAR` with **no** `CHECK` constraint. Method- or type-specific settings and data live in `JSON` (`params`, `attributes`, `metadata`) or encrypted JSON payloads. Adding email OTP or Video KYC is **inserts plus one new bean**, never `ALTER TABLE`. |
| **Internal state machines are locked down** | Statuses owned by the code (`users.status`, `auth_challenges.status`, `customers.status`, `kyc_requests.status`, ...) do have `CHECK` constraints, so impossible states cannot be written even by a bug or a manual SQL edit. |
| **PII is encrypted, uniqueness still enforced** | PAN, DOB, mobile, KYC payloads and provider exchanges are AES-256-GCM ciphertext (`<keyId>:<base64>`). Lookup and uniqueness use HMAC-SHA256 **blind indexes** (`pan_hash`, `value_hash`, `identity_hash`) with a separate key. Masked copies (`pan_masked`, `mobile_masked`) mean reads never need to decrypt for display. |
| **History, not overwrites** | Status changes append to `customer_status_history`; addresses are deactivated, not deleted; KYC attempts, steps and every provider exchange are kept; refresh tokens record their rotation chain; config changes go to `route_config_audit`; security events go to `auth_audit_events`. |
| **Concurrency is explicit** | Mutable aggregates carry `version` for optimistic locking. Rules that must hold across concurrent requests are UNIQUE indexes, not application checks (one customer per user, one in-flight KYC per customer, one active address per type, one active config per KYC type and lender). |

### Conventions
- **IDs:** UUIDv7 in `CHAR(36) CHARACTER SET ascii`. Time-ordered, so InnoDB inserts append to the clustered index like an auto-increment would, yet the IDs are opaque and safe to share across services. Readable in a SQL client; `BINARY(16)` would save 20 bytes per key at the cost of that readability. Append-only, high-volume tables (`auth_audit_events`, `customer_status_history`, `route_config_audit`, `outbox_events`) use `BIGINT AUTO_INCREMENT`, which also gives the outbox its delivery order.
- **Time:** `DATETIME(3)` in UTC (the server runs at `+00:00`, Hibernate writes UTC). `TIMESTAMP` was avoided for its 2038 limit. `updated_at` is maintained by MySQL (`ON UPDATE CURRENT_TIMESTAMP(3)`), which the BFF relies on (§5.3).
- **Charset:** `utf8mb4` / `utf8mb4_0900_ai_ci` for text; `ascii` for IDs, hashes and other machine values (smaller indexes).
- **Naming:** `pk_`, `fk_`, `uk_`, `ck_`, `idx_` prefixes, so a violation message names the rule that was broken.

### Generated-column technique
Several "at most one *active* X" rules need a UNIQUE index that ignores inactive rows. MySQL has no partial indexes, so a **stored generated column** holds the key only while the row is active and `NULL` otherwise; UNIQUE indexes allow any number of `NULL`s:

| Table | Generated column | Rule enforced |
|---|---|---|
| `customer_addresses` | `active_address_type = IF(is_active, address_type, NULL)` | one active address per customer and type; any number of old ones |
| `kyc_requests` | `active_customer_id = IF(status = 'IN_PROGRESS', customer_id, NULL)` | one in-flight KYC attempt per customer, even under concurrent initiate calls |
| `kyc_type_configs` | `active_slot = IF(active, CONCAT(kyc_type, '/', partner_code), NULL)` | one active configuration per KYC type and lender |

---

## 2. `auth_db` — Auth Service

```mermaid
erDiagram
    auth_identities ||--o{ auth_credentials : "identity_id"
    users ||--o{ auth_credentials : "user_id"
    users ||--o{ auth_identities : "user_id"
    sessions ||--o{ refresh_tokens : "session_id"
    auth_identities ||--o{ sessions : "identity_id"
    users ||--o{ sessions : "user_id"
    auth_audit_events {
        bigint id PK
        varchar event_type
        varchar auth_type
        char user_id
        char identity_hash
        char session_id
        char challenge_id
        varchar reason_code
        varchar client_ip
        varchar request_id
        datetime created_at
    }
    auth_challenges {
        char id PK
        varchar auth_type
        varchar identity_type
        char identity_hash
        char user_id
        char secret_hash
        varchar status
        int attempt_count
        int max_attempts
        datetime expires_at
        datetime verified_at
        varchar delivery_reference
        varchar client_ip
        varchar device_id
        datetime created_at
        datetime updated_at
        bigint version
    }
    auth_credentials {
        char id PK
        char user_id FK, UK
        char identity_id FK
        varchar auth_type UK
        varchar credential_key UK
        varchar secret_hash
        json attributes
        varchar status
        int failed_attempts
        datetime last_used_at
        datetime created_at
        datetime updated_at
        bigint version
    }
    auth_identities {
        char id PK
        char user_id FK
        varchar identity_type UK
        char value_hash UK
        varchar value_enc
        varchar value_masked
        varchar status
        datetime verified_at
        datetime created_at
        datetime updated_at
        bigint version
    }
    auth_method_config {
        varchar auth_type PK
        varchar identity_type
        tinyint enabled
        json params
        varchar description
        datetime created_at
        datetime updated_at
    }
    identity_lockouts {
        char identity_hash PK
        varchar auth_type PK
        int failure_count
        datetime window_started_at
        datetime locked_until
        datetime last_failure_at
        datetime updated_at
        bigint version
    }
    refresh_tokens {
        char id PK
        char session_id FK
        char token_hash UK
        datetime issued_at
        datetime expires_at
        datetime rotated_at
        char replaced_by_id
        datetime revoked_at
        varchar revoke_reason
    }
    sessions {
        char id PK
        char user_id FK
        char identity_id FK
        varchar auth_type
        varchar device_id
        varchar client_ip
        varchar user_agent
        datetime created_at
        datetime last_seen_at
        datetime expires_at
        datetime revoked_at
        varchar revoke_reason
        bigint version
    }
    users {
        char id PK
        varchar status
        datetime created_at
        datetime updated_at
        bigint version
    }
```

| Table | Purpose | Key constraints and indexes |
|---|---|---|
| `users` | A person who has authenticated at least once. Deliberately thin; the stable `id` is the `user_id` Customer Service links to. | `ck_users_status` |
| `auth_method_config` | One row per authentication method: identity type it uses, enabled flag, and `params` (OTP length 6, TTL 300 s, 3 attempts, 30 s cooldown, lockout policy). Tuning is a data change. | PK `auth_type`; `params` must be a JSON object |
| `auth_identities` | What a user is known by: mobile now; email, OIDC subject or Aadhaar reference later. Value stored encrypted, with a blind index and a masked copy. | `uk_identity_value (identity_type, value_hash)`: **each identity value belongs to exactly one user**; `idx_identity_user` |
| `auth_credentials` | Long-lived secrets set up by the user: MPIN/password hash, biometric device key, linked SSO account. Empty today; present so those methods need no schema change. | `uk_credential (user_id, auth_type, credential_key)`: one MPIN per user, one biometric key per device |
| `auth_challenges` | One authentication attempt in progress. For OTP: **HMAC of the code, never the code**, expiry, attempts used and allowed. Keyed by `identity_hash`, because the first OTP for a new mobile is sent before any user exists. | `ck_challenge_attempts (attempt_count <= max_attempts)`, `ck_challenge_status`; `idx_challenge_identity (identity_hash, auth_type, status, created_at)` finds the latest pending challenge and counts recent failures |
| `identity_lockouts` | Durable lockout state per identity and method (Redis holds hot counters; this survives a Redis flush). | PK `(identity_hash, auth_type)` |
| `sessions` | A signed-in device. Many per user; each revocable alone (`revoked_at`, `revoke_reason`). | `idx_session_user_active (user_id, revoked_at)` |
| `refresh_tokens` | Rotating refresh tokens, stored as SHA-256 of a 256-bit random value. `replaced_by_id` chains rotations; replaying a rotated token reveals theft and revokes the session. | `uk_refresh_token_hash` |
| `auth_audit_events` | Append-only security log: OTP sent, failed verify, challenge exhausted, lockout, login, refresh, token reuse, logout. Hashes and reason codes only, never OTPs, tokens or raw mobiles. No FKs, so it outlives what it refers to. | `idx_audit_identity`, `idx_audit_user`, `idx_audit_type` (all with `created_at`) |

**Adding a new authentication method**

| Method | Rows | Code |
|---|---|---|
| Email OTP | `auth_method_config ('EMAIL_OTP', 'EMAIL', ...)`; identities of type `EMAIL` | `EmailOtpAuthMethod` bean (+ an email sender) |
| MPIN / password | `auth_method_config ('MPIN', ...)`; `auth_credentials` row with `secret_hash` (argon2) | `MpinAuthMethod` bean |
| Biometric | `auth_credentials` row per device, public key in `attributes`, `credential_key` = device id | `BiometricAuthMethod` bean (challenge = nonce to sign) |
| OAuth / SSO | identity type `OIDC_SUBJECT`; issuer details in `auth_method_config.params` | `OidcAuthMethod` bean |
| Aadhaar OTP | identity type `AADHAAR_REF` (a token, never the Aadhaar number) | `AadhaarOtpAuthMethod` bean |

No existing table changes in any case; the schema test inserts an email identity and an MPIN credential to prove it.

---

## 3. `customer_db` — Customer Service

```mermaid
erDiagram
    customers ||--o{ customer_addresses : "customer_id"
    customers ||--o{ customer_status_history : "customer_id"
    customer_addresses {
        char id PK
        char customer_id FK, UK
        varchar address_type
        varchar source
        varchar line1
        varchar line2
        varchar city
        varchar district
        varchar state
        char pincode
        char country
        char kyc_request_id
        tinyint is_active
        varchar active_address_type UK "generated"
        datetime created_at
        datetime updated_at
        bigint version
    }
    customer_status_history {
        bigint id PK
        char customer_id FK
        varchar from_status
        varchar to_status
        varchar changed_by
        varchar reason
        char reference_id
        char event_id UK
        varchar request_id
        datetime changed_at
    }
    customers {
        char id PK
        char user_id UK
        varchar full_name
        varchar gender
        varchar email
        varchar dob_enc
        varchar pan_enc
        char pan_hash UK
        char pan_masked
        varchar mobile_enc
        varchar mobile_masked
        varchar status
        datetime kyc_verified_at
        char kyc_request_id
        datetime created_at
        datetime updated_at
        bigint version
    }
    idempotency_records {
        char id PK
        varchar scope UK
        char owner_id UK
        varchar idempotency_key UK
        char request_hash
        varchar status
        int response_status
        mediumtext response_body_enc
        datetime created_at
        datetime expires_at
    }
```

| Table | Purpose | Key constraints and indexes |
|---|---|---|
| `customers` | The borrower profile and source of truth for lifecycle status (`REGISTERED → KYC_PENDING → KYC_VERIFIED / KYC_REJECTED`). PAN, DOB and mobile encrypted; `pan_masked` and `mobile_masked` serve every read. `version` provides optimistic locking (ETag / If-Match at the API). | `uk_customer_user (user_id)`: **exactly one customer per Auth user**; `uk_customer_pan (pan_hash)`: **PAN unique while encrypted**; `ck_customer_status`, `ck_customer_gender`, `ck_customer_verified` (KYC_VERIFIED requires `kyc_verified_at`) |
| `customer_addresses` | Any number of addresses by **type** (CURRENT, PERMANENT, KYC) and **source** (SELF_DECLARED, CKYC, ...). Replaced addresses are deactivated, not deleted. KYC-sourced rows reference the KYC request that produced them. | `uk_address_active_per_type`, `ck_address_pincode` (6 digits, not starting with 0), `ck_address_kyc_link` |
| `customer_status_history` | Every transition: from, to, **who** (`customer:<id>` or `service:kyc-service`), **why** (reason code), **when**, the KYC request behind it, and the correlation id. Append-only. | `uk_status_history_event (event_id)`: a redelivered KYC event is a no-op, which makes at-least-once delivery safe |
| `idempotency_records` | `Idempotency-Key` support: request hash plus the encrypted response, replayed for retries with the same key and body; same key with a different body is rejected. Expires after 24 h. | `uk_idempotency (scope, owner_id, idempotency_key)`, `idx_idempotency_expiry` |

`changed_by` / `reason` are plain text rather than foreign keys: actors are other services and users, and history must stay readable after anything else changes.

---

## 4. `kyc_db` — KYC Service

```mermaid
erDiagram
    kyc_requests ||--o{ kyc_customer_status : "effective_request_id"
    kyc_requests ||--o{ kyc_customer_status : "latest_request_id"
    kyc_requests ||--o{ kyc_documents : "request_id"
    kyc_requests ||--o{ kyc_match_results : "request_id"
    kyc_requests ||--o{ kyc_provider_exchanges : "request_id"
    kyc_request_steps ||--o{ kyc_provider_exchanges : "step_id"
    kyc_requests ||--o{ kyc_request_steps : "request_id"
    kyc_type_configs ||--o{ kyc_requests : "config_id"
    kyc_types ||--o{ kyc_requests : "kyc_type"
    kyc_requests ||--o{ kyc_results : "request_id"
    kyc_types ||--o{ kyc_type_configs : "kyc_type"
    kyc_customer_status {
        char customer_id PK
        char latest_request_id FK
        varchar latest_status
        char effective_request_id FK
        varchar effective_status
        datetime verified_at
        datetime updated_at
        bigint version
    }
    kyc_documents {
        char id PK
        char request_id FK
        varchar doc_type
        varchar storage_ref
        char content_sha256
        varchar mime_type
        json metadata
        datetime created_at
    }
    kyc_match_results {
        char id PK
        char request_id FK, UK
        varchar attribute UK
        varchar algorithm
        decimal score
        decimal threshold
        tinyint passed
        json details
        datetime created_at
    }
    kyc_provider_exchanges {
        char id PK
        char request_id FK
        char step_id FK
        varchar provider_code
        varchar operation
        int attempt_no
        mediumtext request_enc
        mediumtext response_enc
        json masked_summary
        int http_status
        varchar outcome
        int latency_ms
        varchar provider_reference
        datetime created_at
    }
    kyc_request_steps {
        char id PK
        char request_id FK, UK
        varchar step_name
        int seq UK
        varchar status
        int attempts
        datetime started_at
        datetime finished_at
        int duration_ms
        varchar error_code
        varchar error_message
    }
    kyc_requests {
        char id PK
        char customer_id UK
        varchar kyc_type FK, UK
        varchar partner_code
        int attempt_no UK
        char config_id FK
        varchar provider_code
        varchar status
        varchar decision_reason
        char active_customer_id UK "generated"
        datetime next_run_at
        int run_attempts
        varchar locked_by
        datetime locked_until
        varchar requested_by
        varchar request_id
        datetime started_at
        datetime completed_at
        datetime customer_notified_at
        datetime created_at
        datetime updated_at
        bigint version
    }
    kyc_results {
        char request_id FK, PK
        varchar kyc_type
        varchar decision
        varchar reference_number_enc
        varchar reference_number_masked
        mediumtext extracted_data_enc
        datetime created_at
    }
    kyc_type_configs {
        char id PK
        varchar kyc_type FK, UK
        varchar partner_code UK
        varchar provider_code
        json params
        int config_version UK
        tinyint active
        varchar active_slot UK "generated"
        datetime created_at
        datetime updated_at
    }
    kyc_types {
        varchar code PK
        varchar display_name
        varchar description
        tinyint enabled
        datetime created_at
        datetime updated_at
    }
    outbox_events {
        bigint id PK
        char event_id UK
        varchar aggregate_type
        char aggregate_id
        varchar event_type
        mediumtext payload_enc
        varchar status
        int attempts
        datetime next_attempt_at
        varchar last_error
        varchar request_id
        datetime created_at
        datetime published_at
    }
```

| Table | Purpose | Key constraints and indexes |
|---|---|---|
| `kyc_types` | Catalogue: CKYC (enabled) plus OKYC, Aadhaar offline XML, DigiLocker, Video KYC, PAN verification (catalogued, disabled). | PK `code` |
| `kyc_type_configs` | Provider and thresholds per type **as data**: `nameMatchThreshold 0.85`, exact DOB, retry and circuit-breaker settings. `partner_code` allows a per-lender override (bonus: KYC type per partner). Versions are kept; each request records the config it ran with. | `uk_config_one_active`, `uk_config_version` |
| `kyc_requests` | One attempt. Many per customer (retry after rejection, other types later). Also the **durable job** for the async worker: `next_run_at`, `run_attempts`, and a lease (`locked_by`, `locked_until`) so instances claim work with `SELECT … FOR UPDATE SKIP LOCKED` and recover jobs from a crashed instance. | `uk_request_one_in_flight`, `uk_request_attempt (customer_id, kyc_type, attempt_no)`, `ck_request_status`, `ck_request_terminal`; `idx_request_due (status, next_run_at)` for the worker, `idx_request_customer (customer_id, created_at)` for history |
| `kyc_request_steps` | Each step (CKYC: SEARCH, DOWNLOAD, MATCH, DECIDE) with status, retries, start/finish, duration and failure code. Step names are data, so other types bring their own. | `uk_step_seq (request_id, seq)` |
| `kyc_provider_exchanges` | **Regulatory audit**: every request and response to a provider, including each retry. Payloads encrypted; `masked_summary` gives a PII-free view; outcome, HTTP status and latency recorded. | `idx_exchange_request` |
| `kyc_results` | Outcome of an attempt: provider reference (the 14-digit CKYC number, encrypted plus masked) and the returned identity data as encrypted JSON. Type-specific fields live inside the JSON. | PK `request_id`, `ck_result_decision` |
| `kyc_match_results` | One row per compared attribute (NAME, DOB, GENDER; FACE later) with score, threshold in force, algorithm and verdict, so every decision can be explained later. | `uk_match_attribute`, `ck_match_score` (0–1) |
| `kyc_documents` | References to documents gathered (CKYC photo now; Aadhaar XML, DigiLocker files, V-CIP recordings later) with checksum. Content is never stored here. | `idx_document_request` |
| `kyc_customer_status` | Read model: each customer's **latest** attempt and **effective** result, updated in the same transaction as each decision. A FAILED (technical) attempt after a VERIFIED one does not un-verify. | `ck_status_effective` (only VERIFIED/REJECTED) |
| `outbox_events` | Transactional outbox: the decision and the event for Customer Service commit together; a relay delivers in `id` order per customer with backoff. The payload includes the KYC address, so it is encrypted. | `uk_outbox_event`, `idx_outbox_due`, `idx_outbox_aggregate` |

**Adding OKYC or Video KYC:** enable the row in `kyc_types`, insert its `kyc_type_configs` row (provider, thresholds), and add a `KycWorkflow` bean with its own steps (e.g. Video KYC: `SCHEDULE`, `AGENT_SESSION`, `FACE_MATCH`, `DECIDE`). Steps, exchanges, match scores (e.g. attribute `FACE`), documents (e.g. `VIDEO`) and results all fit the existing tables. The schema test runs a complete Video KYC attempt through every table with inserts only.

---

## 5. `bff_db` — BFF routing configuration

```mermaid
erDiagram
    routes ||--o{ route_rules : "route_id"
    routes ||--o{ route_targets : "route_id"
    downstream_services ||--o{ route_targets : "service_code"
    downstream_services {
        varchar code PK
        varchar base_url
        varchar audience
        int connect_timeout_ms
        int default_timeout_ms
        tinyint enabled
        datetime created_at
        datetime updated_at
    }
    error_mappings {
        char id PK
        varchar service_code UK
        varchar downstream_code UK
        varchar public_code
        int http_status
        varchar public_message
        datetime created_at
        datetime updated_at
    }
    route_config_audit {
        bigint id PK
        varchar entity_type
        varchar entity_id
        varchar action
        json before_state
        json after_state
        varchar changed_by
        varchar request_id
        datetime changed_at
    }
    route_rules {
        char id PK
        char route_id FK, UK
        varchar rule_type
        varchar phase UK
        int execution_order UK
        json params
        tinyint enabled
        datetime created_at
        datetime updated_at
    }
    route_targets {
        char id PK
        char route_id FK, UK
        int target_order UK
        varchar service_code FK
        varchar http_method
        varchar path_template
        varchar response_key
        tinyint required
        int timeout_ms
        int retry_attempts
        tinyint forward_body
        tinyint forward_query
        json injected_fields
        datetime created_at
        datetime updated_at
    }
    routes {
        char id PK
        varchar route_key UK
        varchar http_method UK
        varchar path_pattern UK
        varchar mode
        int timeout_ms
        int priority
        tinyint enabled
        varchar description
        datetime created_at
        datetime updated_at
        bigint version
    }
```

| Table | Purpose | Key constraints and indexes |
|---|---|---|
| `downstream_services` | Internal services the BFF can call: base URL (seeded from environment variables via Flyway placeholders), service-token audience, connect/read timeouts. | PK `code`, `ck_downstream_timeouts` |
| `routes` | A public endpoint: method + path pattern, mode (`PROXY` or `AGGREGATE`), end-to-end timeout, priority, and an `enabled` flag to switch it off without deleting. | `uk_route_endpoint (http_method, path_pattern)`, `uk_route_key`, `ck_route_*` |
| `route_targets` | Where a route goes. `path_template` may use context variables (`{customerId}`, `{userId}`) that **only ever come from the verified token**, so a client can never address another customer's data. `injected_fields` are merged into the forwarded body (e.g. `authType: MOBILE_OTP`). AGGREGATE routes have several targets merged under `response_key`; `required = false` parts degrade gracefully. | `uk_target_order`, `fk_target_service`, **`ck_target_retry`: retries only allowed on GET targets**, `ck_target_path` |
| `route_rules` | Ordered rules per route and phase. PRE rules may reject (`AUTH_REQUIRED`, `CUSTOMER_STATUS_IN`, `RATE_LIMIT`); POST rules run after success (`EVICT_CUSTOMER_CONTEXT`, `EVICT_SESSION_CACHE`). `params` is the rule's own JSON, validated per rule type when routes load. | `uk_rule_order (route_id, phase, execution_order)`; `ON DELETE CASCADE` from routes |
| `error_mappings` | Downstream error code to public code, status and message; `'*'` applies to any service. Ensures, for example, that an internal service-auth failure reaches the app as 502, not as a 401 it would treat as "session expired". | `uk_error_mapping (service_code, downstream_code)` |
| `route_config_audit` | Who changed which config row, when, before and after. Written by the admin API in the same transaction as the change. | `idx_config_audit_entity` |

### 5.1 Seeded routes
All nine mandatory APIs plus `GET /v1/home` (AGGREGATE: profile + KYC, KYC optional) and `GET /v1/customers/me/addresses`, **seeded disabled** to demonstrate `ROUTE_DISABLED`. `GET /v1/kyc/history` is **deliberately not seeded**: the evaluation adds it live.

| Route | Rules (PRE, in order) | POST |
|---|---|---|
| `POST /v1/auth/otp/send` | RATE_LIMIT body.mobile 3/600 s (fail closed), RATE_LIMIT ip 100/600 s | |
| `POST /v1/auth/otp/verify` | RATE_LIMIT body.mobile 10/600 s | |
| `POST /v1/auth/token/refresh` | RATE_LIMIT ip 30/600 s | |
| `POST /v1/auth/logout` | AUTH_REQUIRED | EVICT_SESSION_CACHE |
| `POST /v1/customers/register` | AUTH_REQUIRED, RATE_LIMIT user 10/h | EVICT_CUSTOMER_CONTEXT |
| `GET`, `PATCH /v1/customers/me` | AUTH_REQUIRED, CUSTOMER_STATUS_IN any registered | |
| `POST /v1/kyc/ckyc/initiate` | AUTH_REQUIRED, **CUSTOMER_STATUS_IN REGISTERED / KYC_REJECTED**, RATE_LIMIT customer 5/h | EVICT_CUSTOMER_CONTEXT |
| `GET /v1/kyc/status`, `GET /v1/home` | AUTH_REQUIRED, CUSTOMER_STATUS_IN any registered | |

### 5.2 Adding a public API (the live demo)
`scripts/sql/add-kyc-history-route.sql` publishes `GET /v1/kyc/history` with four inserts: one route,
one target (`KYC GET /internal/kyc/customers/{customerId}/requests`, one retry since it is a GET) and two
rules (`AUTH_REQUIRED`, `CUSTOMER_STATUS_IN`). The BFF schema test executes that exact file, so the
script used in the demo is known to run.

```bash
docker compose exec -T mysql mysql -u"$BFF_DB_USER" -p"$BFF_DB_PASSWORD" bff_db < scripts/sql/add-kyc-history-route.sql
```
The route then goes live without a BFF restart, either immediately via the admin refresh endpoint or
automatically on the next fingerprint check (§5.3).

### 5.3 Cache coherence without triggers
The BFF caches the compiled route table (in memory and in Redis). To notice edits made directly in SQL, it periodically runs one cheap query: the row count and latest `updated_at` of each config table. A different fingerprint triggers a reload. Changes through the admin API also invalidate immediately (Redis pub/sub) and are audited with the caller's identity.

*Why not triggers:* triggers could bump a version counter and write audit rows for every change. But with binary logging on (MySQL's default), creating a trigger requires `SUPER` or a server-wide `log_bin_trust_function_creators` relaxation. A least-privilege service user is refused with error 1419; this was tested on MySQL 8.4. Requiring elevated database privileges for routing config is the wrong trade, so the fingerprint plus admin-API audit is used instead.

---

## 6. Cross-service references

| Reference | Held in | Points to | Kept consistent by |
|---|---|---|---|
| `customers.user_id` | customer_db | `auth_db.users.id` | Taken from the verified token (via the BFF), never from the request body; one customer per user enforced by UNIQUE |
| `customers.mobile_enc` | customer_db | `auth_db.auth_identities` (MOBILE) | Copied from Auth's internal API at registration |
| `kyc_requests.customer_id` | kyc_db | `customer_db.customers.id` | Taken from the BFF-resolved context; PII fetched from Customer Service's restricted `kyc-profile` endpoint |
| `customer_addresses.kyc_request_id`, `customer_status_history.reference_id`, `event_id` | customer_db | `kyc_db.kyc_requests.id`, `kyc_db.outbox_events.event_id` | Delivered by the outbox relay; UNIQUE `event_id` makes redelivery idempotent |

---

## 7. How it was verified
- **Schema tests** (`*SchemaMigrationIT`, one per service, Testcontainers + MySQL 8.4, the same image and server settings as Compose): 40 checks. Migrations apply cleanly, and each important constraint is exercised by trying to violate it: duplicate identity, PAN or user; second in-flight KYC; second active address; out-of-range attempts and scores; retries on POST targets; unknown services; cascades. Extensibility is shown by running an email identity, an MPIN credential and a full Video KYC attempt through inserts alone.
- **Full stack:** all four services started under Docker Compose and applied their own migrations as their **restricted** MySQL users (the test containers use a broader user); seed placeholders resolved from the environment; `docs/ddl/*.sql` was exported from that running database.

## 8. Changes from the Phase 1 overview
| Phase 1 said | Now | Why |
|---|---|---|
| Encrypted columns `VARBINARY` | `VARCHAR`/`MEDIUMTEXT` holding `<keyId>:<base64>` | Key id travels with the value (rotation), and it is readable in a SQL client |
| `kyc_type_configs.partner_code` nullable | `NOT NULL DEFAULT 'DEFAULT'` | `NULL` would defeat the uniqueness of the active config |
| BFF config version via counter | Fingerprint of counts and `updated_at` | Triggers need elevated privileges (error 1419) |
| — | Added `kyc_request_steps`, `kyc_documents`, `route_config_audit`, `identity_lockouts`, `auth_credentials` details, `outbox_events.id` ordering | Fuller coverage of the PDF's schema requirements |
| `route_targets` basic | Added `injected_fields`, `retry_attempts` (GET only), `forward_body`, `forward_query` | Needed to route OTP calls generically and to enforce "retries only for idempotent calls" in the data model |
