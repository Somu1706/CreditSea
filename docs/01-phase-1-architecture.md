# CreditSea Lending Platform — Phase 1: Requirements Analysis & Architecture

> Status: **Draft for approval** · Scope: Phase 1 only. No code yet.
> Sources: `Technical_Assignment_Lending_Platform_Microservices.pdf` (the authoritative spec) and the implementation prompt.
> Where the two differ, the PDF wins. Each difference is listed in §0.

---

## 0. Changes from the implementation prompt (and why)

The prompt is a good starting point. Checking it against the PDF turned up gaps, plus a few choices that would hurt the evaluation. Here is each change.

| # | Prompt says / omits | Change | Why |
|---|---|---|---|
| C1 | Spring Boot **3.x** | **Spring Boot 4.1.x** (Spring Framework 7) | Spring Boot 3.5's open-source support ended on 30 Jun 2026, so a fresh fintech build on an unsupported framework is a red flag in review. 4.1 is the current supported line. |
| C2 | Java 21 "or latest LTS" | **Java 21 LTS** by default, with **Java 25 LTS** as a one-line switch (see D1) | The workspace I compile in has only JDK 21. The PDF says "latest stable version". You choose. |
| C3 | Omits E2E step 8 | **Add a route row at runtime (`GET /v1/kyc/history`) and have it work with no redeploy.** Needs a BFF admin API, cache refresh, and a KYC history endpoint. | This is in the PDF's live demo script and directly tests the 20% "BFF design" criterion. |
| C4 | "Cache route configuration" only | BFF also caches **JWKS, session/token context and customer context**, each with explicit eviction | The PDF asks for caching of "resolved token/session context". |
| C5 | Generic "per-route rate limits" | The rate-limit rule can key on **IP, user, customer or a request-body field** (e.g. `mobile`), hashed before it is used as a Redis key | The PDF example is "OTP send: 3 per mobile per 10 min". That isn't possible unless the key can come from the body. |
| C6 | No internal API contract | Use the PDF's **exact internal paths** (`/internal/auth/*`, `/internal/customers/*`, `/internal/kyc/*`) | Evaluators call these from Postman. |
| C7 | "Encrypt PAN" | Encrypt PAN and add a **blind index** (`pan_hash` = HMAC-SHA256) with a UNIQUE index | The PDF asks for "PAN unique across customers while stored encrypted". Random-IV encryption alone can't enforce uniqueness. |
| C8 | KYC steps not modelled | **`kyc_request_steps`** table holding timings, retry counts and failure reasons | Explicit PDF schema requirement. |
| C9 | Doesn't mention commit history | **One or more commits per phase**, never squashed | PDF deliverable #7. |
| C10 | Status lock only after KYC_VERIFIED | Also lock name, DOB and PAN **while `KYC_PENDING`** | Editing PAN mid-verification would make the KYC result meaningless. |
| C11 | All tests in Phase 11 | **Unit and integration tests written with each service**. Phase 11 adds cross-service and negative-path coverage. | Leaving tests to the end means debugging four services at once. |
| C12 | Fixed test PANs only | Fixed PANs plus **pattern-based scenario PANs** so the E2E collection can be **re-run** without hitting the duplicate-PAN rule | PAN is unique. A hard-coded happy-path PAN would fail on the second Newman run. |
| C13 | Docker build implied | **Maven runs inside a multi-stage Docker build** | The evaluator's machine has *only* Docker, with no JDK or Maven. |
| C14 | — | Bonus items done cheaply: **transactional outbox** (KYC → Customer), **circuit breaker** on CERSAI, **config-driven `/v1/home` aggregation**, **DPDP/RBI note**, **per-partner KYC type flag** in config | Each is small once the core design is right, and each is listed as a bonus. |

### Environment constraints (at the time of Phase 1 — since resolved)

> Both constraints below were lifted during the work: Maven Central and Docker Hub were allowed, so every module was compiled, all unit and Testcontainers integration tests were run, and the full Compose stack and the Newman suite were run end to end.

- **Maven Central (`repo.maven.apache.org`) is blocked** by this workspace's network allowlist, so I can't download dependencies or compile the project here yet. To fix it, add `repo.maven.apache.org` under claude.ai → Settings → Capabilities (allowed domains). Until that's done, I'll write the code but mark it as **not compiled**.
- **No Docker daemon is available here.** `docker compose`, Testcontainers integration tests and the Newman E2E run can only be verified on your machine. I'll keep unit tests (pure JUnit and Mockito) separate from integration tests (`*IT`, run by Failsafe) so the unit suite runs here once Maven works.

---

## 1. Requirement breakdown

Mandatory (**M**) and bonus (**B**) requirements, with where each is handled.

### 1.1 BFF
| Req | Type | Design element |
|---|---|---|
| Only public entry point; downstream on the internal network only | M | Docker networks `edge` (BFF only) and `internal`. Internal ports bound to `127.0.0.1` for evaluation. |
| Validate the bearer token; resolve customer_id and session context | M | Local RS256 check against cached JWKS, then a cached session check (via introspection) and a cached customer context (§8.2) |
| Forward context in headers | M | `X-User-Id`, `X-Customer-Id`, `X-Session-Id`, `X-Request-Id`, plus a service token |
| Routing from MySQL, no if/else | M | `routes` and `route_targets`, matched with Spring `PathPatternParser` |
| Per-route timeout; enable/disable; ordered rules with params | M | `routes.timeout_ms`, `routes.enabled`, `route_rules(execution_order, params JSON)` |
| Rules: auth_required, customer-status precondition, rate limit | M | `RouteRule` strategy beans: `AUTH_REQUIRED`, `CUSTOMER_STATUS_IN`, `RATE_LIMIT` |
| Redis caching of route config, with invalidation | M | Redis snapshot, local compiled table, pub/sub invalidation, admin refresh endpoint |
| Uniform envelope; central error mapping | M | `ApiResponse<T>` envelope; `ErrorMapper` plus an `error_mappings` table for overrides |
| New public API with only a config row (live demo step 8) | M | Admin API, or SQL followed by `POST /internal/admin/routes/cache/refresh` |
| `GET /v1/home` aggregation | B | A route with 2 `route_targets` merged under `profile` and `kyc` (still config-driven) |

### 1.2 Auth
| Req | Type | Design element |
|---|---|---|
| `AuthMethod` strategy with `initiate()` and `verify()`, selected by `auth_type` | M | `AuthMethodRegistry` maps `AuthType` to an `AuthMethod` bean |
| 6-digit OTP via mock SMS; hashed; 5-minute expiry; 3 attempts; 30-second cooldown; lockout | M | `OtpPolicy` (values from `auth_method_config`), HMAC-SHA256 OTP hash, Redis `SET NX EX` cooldown, `identity_lockouts` |
| Access JWT 15 min; refresh 30 days; revocable; rotation; multiple sessions | M | RS256 JWT; opaque refresh token stored hashed; rotation with reuse detection; `sessions` 1:N per user |
| Stable `user_id` on first verify | M | `users` and `auth_identities` created in one transaction on first successful verify |
| Introspection and/or JWKS | M | Both: `/.well-known/jwks.json` and `POST /internal/auth/introspect` |
| Audit failed attempts and lockouts, no secrets | M | `auth_audit_events`, which stores only an identity hash and never OTPs or tokens |
| New methods with **no change to existing tables** | M | Methods are rows (`auth_method_config`), identities are typed rows, credentials hold method-specific JSON |

### 1.3 Customer
| Req | Type | Design element |
|---|---|---|
| Register: name, DOB, gender, email, PAN, address; mobile **from Auth** | M | Customer calls `GET /internal/auth/users/{userId}/identities`. Mobile is never taken from the client. |
| PAN regex, age 18–65, email, 6-digit PIN code | M | Bean Validation plus custom `@ValidPan`, `@EligibleAge` (Asia/Kolkata clock), `@IndianPincode` |
| One customer per user; Idempotency-Key | M | UNIQUE(`user_id`) and an `idempotency_records` table (key + request hash, then replay) |
| Get / partial update; KYC fields read-only | M | `PATCH` with JSON Merge Patch semantics and a field lock policy driven by status |
| Encrypt PAN and DOB; mask PAN | M | AES-256-GCM `AttributeConverter`; `XXXXX1234X` masking in responses and logs |
| Status lifecycle and full history (who, when, why) | M | `CustomerStatus` state machine and `customer_status_history` |
| Optimistic locking | M | `@Version`; `ETag` on GET; `If-Match` required on PATCH (412/428) |
| Multiple addresses by type and source | M | `customer_addresses(address_type, source, kyc_request_id)` |

### 1.4 KYC
| Req | Type | Design element |
|---|---|---|
| CKYC search → download → match → decide → notify | M | `KycWorkflow` per type; the CKYC workflow is a sequence of `KycStep` beans |
| Fuzzy name match with configurable threshold; exact DOB; store scores | M | `NameMatcher` (normalisation, Jaro-Winkler, token-set); `kyc_match_results` |
| Async: 202 with `kyc_request_id` and IN_PROGRESS; polling | M | DB-backed job queue (`SKIP LOCKED`), triggered right after commit |
| Retry with backoff, timeouts; mock can time out or error | M | Spring Framework 7 retry (exponential with jitter), client timeouts, Resilience4j circuit breaker (B) |
| Audit every registry request and response, with PII encrypted | M | `kyc_provider_exchanges`: payload encrypted, plus a masked summary |
| Future types with no core-table change; per-type config as data | M | `kyc_types`, `kyc_type_configs` (JSON params, optional `partner_code`), JSON result payloads |
| Multiple attempts; effective result easy to find | M | `kyc_requests.attempt_no` and a `kyc_customer_status` projection |

### 1.5 Mocks, platform, deliverables
| Req | Design element |
|---|---|
| Mock SMS: dev-only OTP retrieval | `@Profile("dev")` controller `GET /dev/messages/latest?mobile=` (bean absent in `prod`); SMS log stored in memory |
| Mock CERSAI scenarios | Found/verified, not found, name mismatch, DOB mismatch, timeout, transient-then-success, permanent error (§9.4) |
| Service-to-service auth (explain trade-off) | Short-lived HMAC-signed service tokens with per-caller secrets and per-endpoint caller allowlists (§8.3) |
| JSON logs, X-Request-Id, health | Spring Boot structured logging (ECS), MDC filter, Actuator liveness and readiness |
| No OTP/PAN/DOB/tokens in logs | No logging of DTOs; masked `toString()`; a log-masking safety net; tests that assert the rule |
| One-command start/stop | `start.sh` (build, up, `--wait`, print URLs) and `stop.sh` (`down -v`) |
| 5 Postman collections and an environment; automatic variable passing; Newman | Test scripts set variables; `scripts/run-e2e.sh` runs Newman in Docker |
| Docs: README, design note, ERD, DDL, Redis keys, test data | Phase 12 (the ERD and DDL come in Phase 3) |

---

## 2. High-level architecture

```mermaid
flowchart TB
    client["Mobile / Web client"]
    subgraph edge["Docker network: edge (public)"]
        bff["BFF :8080<br/>token resolution · config-driven routing<br/>rule engine · rate limits · envelope"]
    end
    subgraph internal["Docker network: internal (not public; ports bound to 127.0.0.1 for evaluation)"]
        auth["Auth Service :8081<br/>pluggable AuthMethods · JWT · sessions"]
        cust["Customer Service :8082<br/>profile · lifecycle · PII encryption"]
        kyc["KYC Service :8083<br/>CKYC workflow · async worker · outbox"]
        sms["Mock SMS :8091"]
        cersai["Mock CERSAI :8092"]
        mysql[("MySQL 8<br/>bff_db · auth_db · customer_db · kyc_db<br/>one DB user per schema")]
        redis[("Redis 7<br/>ACL user per service<br/>bff:* · auth:*")]
    end
    client -- "HTTPS + Bearer" --> bff
    bff -- "service token" --> auth
    bff -- "service token" --> cust
    bff -- "service token" --> kyc
    auth --> sms
    cust -- "verified mobile lookup" --> auth
    kyc -- "kyc-profile (PII, kyc-service only)" --> cust
    kyc -. "status + KYC address (outbox relay)" .-> cust
    kyc --> cersai
    bff --- mysql
    auth --- mysql
    cust --- mysql
    kyc --- mysql
    bff --- redis
    auth --- redis
```

**Boundaries are enforced, not just agreed:**
- **MySQL:** each service connects as its own user (`bff_svc`, `auth_svc`, and so on) with `GRANT ... ON <own>_db.*` only. A cross-schema query fails with an access-denied error.
- **Redis:** Redis 7 ACL users are restricted to their own key prefix (`~bff:*`, `~auth:*`).
- **Network:** downstream containers are not attached to the `edge` network. Host port mappings bind to `127.0.0.1` for evaluation only.

### 2.1 Synchronous vs asynchronous

| Interaction | Style | Reason |
|---|---|---|
| Client → BFF → service | Sync HTTP | Request/response UX; per-route timeouts |
| Customer → Auth (verified mobile) | Sync, at registration only | Auth is the source of truth for identities, and keeping PII out of the JWT avoids leaking it |
| KYC initiate | **Async** (202 + poll) | Registry latency runs to seconds, and retries add more |
| KYC → Customer (status + address) | **Transactional outbox, then an internal API call**, at-least-once, ordered per customer, deduplicated by `event_id` | The decision and "notify Customer" are committed atomically, and the outcome survives a Customer Service outage. A broker isn't needed at this scale. Swapping the relay for a Kafka publisher later touches one class. |

---

## 3. Service responsibilities

| Service | Owns | Does **not** do |
|---|---|---|
| **BFF** | Public API surface, route and rule config, token-to-context resolution, rate limiting, response shaping, aggregation | Business rules, persistence of domain data |
| **Auth** | Users, identities, credentials, challenges (OTP), sessions, refresh tokens, signing keys, auth audit | Customer profile, KYC |
| **Customer** | Borrower profile, PII encryption, addresses, lifecycle status and history, idempotency | Verifying identity documents (only *records* the KYC outcome) |
| **KYC** | KYC types and config, attempts, steps, provider exchanges (audit), match results, decisions, outbox | Owning the customer's status (it *requests* the change) |
| **Mock SMS** | Simulated delivery; dev-only message lookup | — |
| **Mock CERSAI** | CKYC search and download with deterministic scenarios | — |

A shared library, `platform-commons`, holds **cross-cutting code only, with no domain logic**: envelope and problem types, correlation-ID filter, service-token signer and verifier, AES-GCM and HMAC crypto, masking utilities, base exception handler. The trade-off is a small amount of compile-time coupling in exchange for no duplicated security code. It is versioned with the monorepo.

---

## 4. Database design overview

General conventions:
- IDs are **UUIDv7 stored as `CHAR(36)`**. They are time-ordered, so B-tree inserts stay localised, and they stay readable when evaluators query MySQL. `BINARY(16)` would save space; I chose readability.
- `created_at` and `updated_at` are `TIMESTAMP(3)`, in UTC.
- Aggregates that can change carry `version BIGINT` for optimistic locking.
- Extensible attributes are `JSON` columns, validated in code against a per-type schema.
- Enum-like columns are `VARCHAR` plus application enums, not MySQL `ENUM`. **Adding a type is a row or a code change, never a DDL change.**
- Full DDL and the detailed ERD come in **Phase 3**. Below are the tables and the decisions behind them.

### 4.1 `bff_db`
```mermaid
erDiagram
    downstream_services ||--o{ route_targets : "serves"
    routes ||--|{ route_targets : "has 1..N"
    routes ||--o{ route_rules : "has ordered"
    routes ||--o{ route_config_audit : "changes logged"
    downstream_services {
        varchar code PK
        varchar base_url
        int default_timeout_ms
        bool enabled
    }
    routes {
        char id PK
        varchar route_key UK
        varchar http_method
        varchar path_pattern
        varchar mode
        int timeout_ms
        int priority
        bool enabled
        bigint version
    }
    route_targets {
        char id PK
        char route_id FK
        varchar service_code FK
        varchar method
        varchar path_template
        varchar response_key
        bool required
        int target_order
    }
    route_rules {
        char id PK
        char route_id FK
        varchar rule_type
        varchar phase
        int execution_order
        json params
        bool enabled
    }
    route_config_audit {
        bigint id PK
        char route_id
        varchar action
        json before_state
        json after_state
        varchar changed_by
        timestamp changed_at
    }
    error_mappings {
        bigint id PK
        varchar service_code
        varchar downstream_code
        varchar public_code
        int http_status
    }
```
- `routes` has UNIQUE(`http_method`, `path_pattern`). `route_rules` has UNIQUE(`route_id`, `phase`, `execution_order`).
- `path_template` uses context variables such as `/internal/kyc/customers/{customerId}/latest`. **The client can never supply `customerId`**; it always comes from the resolved context, which closes off IDOR attacks by construction.
- `downstream_services.base_url` is seeded by Flyway placeholders from environment variables, so nothing is hard-coded.
- `mode` is `PROXY` (one target) or `AGGREGATE` (fan-out in parallel, merge by `response_key`, `required=false` targets degrade gracefully).

### 4.2 `auth_db`
```mermaid
erDiagram
    users ||--o{ auth_identities : "has"
    auth_identities ||--o{ auth_credentials : "secured by"
    users ||--o{ sessions : "has"
    sessions ||--o{ refresh_tokens : "rotates"
    auth_method_config ||--o{ auth_challenges : "governs"
    users {
        char id PK
        varchar status
        bigint version
        timestamp created_at
    }
    auth_identities {
        char id PK
        char user_id FK
        varchar identity_type
        char value_hash
        varbinary value_enc
        timestamp verified_at
    }
    auth_credentials {
        char id PK
        char identity_id FK
        varchar auth_type
        varchar secret_hash
        json attributes
        varchar status
    }
    auth_method_config {
        varchar auth_type PK
        bool enabled
        varchar identity_type
        json params
    }
    auth_challenges {
        char id PK
        varchar auth_type
        varchar identity_type
        char identity_hash
        varchar secret_hash
        timestamp expires_at
        int attempt_count
        int max_attempts
        varchar status
    }
    sessions {
        char id PK
        char user_id FK
        char identity_id
        varchar auth_type
        varchar device_id
        timestamp expires_at
        timestamp revoked_at
        varchar revoke_reason
    }
    refresh_tokens {
        char id PK
        char session_id FK
        char token_hash UK
        timestamp expires_at
        timestamp rotated_at
        char replaced_by
        timestamp revoked_at
    }
    identity_lockouts {
        char identity_hash PK
        varchar auth_type
        int failure_count
        timestamp locked_until
    }
    auth_audit_events {
        bigint id PK
        varchar event_type
        char user_id
        char identity_hash
        varchar auth_type
        varchar reason
        varchar request_id
        timestamp created_at
    }
```
- `auth_identities` has UNIQUE(`identity_type`, `value_hash`), so **each identity value belongs to exactly one user**. The mobile number is stored encrypted, with an HMAC blind index for lookup.
- **Adding email OTP:** insert an `auth_method_config` row (`EMAIL_OTP`, identity type `EMAIL`) and add one `EmailOtpAuthMethod` bean. **Adding MPIN:** an `auth_credentials` row (`auth_type=MPIN`, bcrypt/argon2 `secret_hash`). **Adding biometric:** an `auth_credentials` row holding the device public key in `attributes`. **Adding SSO:** an identity type of `OIDC_SUBJECT`. No existing table changes.
- `auth_challenges` has an index on (`identity_hash`, `auth_type`, `status`, `created_at`). The OTP hash is HMAC-SHA256 with a server pepper plus the challenge ID. A bare SHA-256 of a 6-digit code could be brute-forced offline in milliseconds.
- `refresh_tokens.token_hash` is SHA-256 of a 256-bit random token. If a rotated token is used again, that's treated as theft and **the whole session is revoked**.

### 4.3 `customer_db`
```mermaid
erDiagram
    customers ||--o{ customer_addresses : "has"
    customers ||--o{ customer_status_history : "transitions"
    customers {
        char id PK
        char user_id UK
        varbinary mobile_enc
        varchar full_name
        varbinary dob_enc
        varchar gender
        varchar email
        varbinary pan_enc
        char pan_hash UK
        varchar pan_masked
        varchar status
        timestamp kyc_verified_at
        bigint version
    }
    customer_addresses {
        char id PK
        char customer_id FK
        varchar address_type
        varchar source
        varchar line1
        varchar city
        varchar state
        char pincode
        char kyc_request_id
        bool active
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
        timestamp changed_at
    }
    idempotency_records {
        char id PK
        char user_id
        varchar idem_key
        char request_hash
        int response_status
        json response_body
        timestamp expires_at
    }
```
- UNIQUE(`user_id`) enforces one customer per Auth user. UNIQUE(`pan_hash`) makes PAN unique while it stays encrypted. `idempotency_records` has UNIQUE(`user_id`, `idem_key`).
- `customer_status_history.event_id` is UNIQUE, so outbox redelivery is **naturally idempotent**.
- Addresses: `address_type` ∈ {CURRENT, PERMANENT, KYC}; `source` ∈ {SELF_DECLARED, CKYC, …}. Only one active address per (customer, type), enforced in code and backed by a functional unique index on a generated column.
- `pan_masked` (`XXXXX1234X`) is stored, so reads never need to decrypt the PAN.

### 4.4 `kyc_db`
```mermaid
erDiagram
    kyc_types ||--o{ kyc_type_configs : "configured by"
    kyc_types ||--o{ kyc_requests : "typed"
    kyc_requests ||--|{ kyc_request_steps : "tracked by"
    kyc_requests ||--o{ kyc_provider_exchanges : "audited"
    kyc_requests ||--o| kyc_results : "produces"
    kyc_requests ||--o{ kyc_match_results : "scored"
    kyc_requests ||--o{ kyc_documents : "collects"
    kyc_types {
        varchar code PK
        varchar display_name
        bool enabled
    }
    kyc_type_configs {
        char id PK
        varchar kyc_type FK
        varchar partner_code
        varchar provider_code
        json params
        bool active
        int config_version
    }
    kyc_requests {
        char id PK
        char customer_id
        varchar kyc_type FK
        int attempt_no
        varchar status
        varchar decision_reason
        varchar provider_code
        int config_version
        timestamp next_run_at
        int run_attempts
        timestamp completed_at
        bigint version
    }
    kyc_request_steps {
        char id PK
        char request_id FK
        varchar step_name
        int seq
        varchar status
        int attempts
        timestamp started_at
        timestamp finished_at
        int duration_ms
        varchar error_code
    }
    kyc_provider_exchanges {
        char id PK
        char request_id FK
        char step_id
        varchar operation
        varbinary request_enc
        varbinary response_enc
        json masked_summary
        int http_status
        int latency_ms
        varchar outcome
    }
    kyc_results {
        char request_id PK
        varchar reference_number
        varbinary extracted_data_enc
        varchar decision
    }
    kyc_match_results {
        char id PK
        char request_id FK
        varchar attribute
        varchar algorithm
        decimal score
        decimal threshold
        bool passed
    }
    kyc_documents {
        char id PK
        char request_id FK
        varchar doc_type
        varchar storage_ref
        char sha256
        json metadata
    }
    kyc_customer_status {
        char customer_id PK
        varchar effective_status
        char effective_request_id
        char latest_request_id
        timestamp updated_at
    }
    outbox_events {
        char id PK
        varchar aggregate_id
        varchar event_type
        json payload
        varchar status
        int attempts
        timestamp next_attempt_at
    }
```
- **Adding OKYC or Video KYC:** insert into `kyc_types` and `kyc_type_configs`, and add a `KycWorkflow` bean with its own `KycStep`s. Steps, results, scores, documents and exchanges are all generic. Type-specific data goes in JSON or encrypted payloads. **No core DDL changes.**
- **Only one in-flight attempt per customer** is enforced at the database level: a generated column `active_customer_id` (= customer_id when the status is INITIATED or IN_PROGRESS, else NULL) with a UNIQUE index.
- **The effective result** is held in `kyc_customer_status`, which is updated in the same transaction as each decision. A later FAILED attempt (registry outage) doesn't overwrite an earlier VERIFIED.
- `kyc_requests` has an index on (`status`, `next_run_at`) for the worker poll, and on (`customer_id`, `created_at`) for history.
- `kyc_type_configs.partner_code` (nullable) provides the per-lender KYC feature flag (bonus).

---

## 5. API interaction flow

### 5.1 Public → internal route map (seeded as BFF config rows)

| Public | Auth | Rules (in order) | Downstream |
|---|---|---|---|
| `POST /v1/auth/otp/send` | No | RATE_LIMIT(body.mobile, 3/600s), RATE_LIMIT(ip, 20/600s) | Auth `POST /internal/auth/initiate` (`auth_type=MOBILE_OTP`) |
| `POST /v1/auth/otp/verify` | No | RATE_LIMIT(body.mobile, 10/600s) | Auth `POST /internal/auth/verify` |
| `POST /v1/auth/token/refresh` | No | RATE_LIMIT(ip, 30/600s) | Auth `POST /internal/auth/refresh` |
| `POST /v1/auth/logout` | Yes | AUTH_REQUIRED · post-phase EVICT_SESSION_CACHE | Auth `POST /internal/auth/logout` |
| `POST /v1/customers/register` | Yes | AUTH_REQUIRED · post-phase EVICT_CUSTOMER_CONTEXT | Customer `POST /internal/customers` |
| `GET /v1/customers/me` | Yes | AUTH_REQUIRED, CUSTOMER_STATUS_IN(any registered) | Customer `GET /internal/customers/{customerId}` |
| `PATCH /v1/customers/me` | Yes | AUTH_REQUIRED, CUSTOMER_STATUS_IN(any registered) | Customer `PATCH /internal/customers/{customerId}` |
| `POST /v1/kyc/ckyc/initiate` | Yes | AUTH_REQUIRED, **CUSTOMER_STATUS_IN(REGISTERED, KYC_REJECTED)**, RATE_LIMIT(customer, 5/3600s) · post EVICT_CUSTOMER_CONTEXT | KYC `POST /internal/kyc/CKYC/initiate` |
| `GET /v1/kyc/status` | Yes | AUTH_REQUIRED, CUSTOMER_STATUS_IN(any registered) | KYC `GET /internal/kyc/customers/{customerId}/latest` |
| `GET /v1/home` (B) | Yes | AUTH_REQUIRED, CUSTOMER_STATUS_IN(any registered) | AGGREGATE: Customer profile and KYC latest |
| `GET /v1/kyc/history` | Yes | *Not seeded; added live in demo step 8* | KYC `GET /internal/kyc/customers/{customerId}/requests` |

Rules are evaluated in `execution_order`. **Customer context is resolved lazily**, only when a rule or path template needs it, so `/v1/auth/*` never calls Customer Service.

### 5.2 Response envelope
```json
{ "success": true,
  "data": { "...": "..." },
  "error": null,
  "meta": { "requestId": "01J...", "timestamp": "2026-11-28T05:18:00Z" } }

{ "success": false, "data": null,
  "error": { "code": "CUSTOMER_NOT_REGISTERED", "message": "Complete registration before starting KYC.", "details": [] },
  "meta": { "requestId": "01J...", "timestamp": "..." } }
```
Internal services return RFC 9457 `application/problem+json` with a `code` extension. The BFF maps it to the envelope; unknown 5xx → `502 DOWNSTREAM_ERROR`, timeout → `504 UPSTREAM_TIMEOUT`. **Stack traces never cross a service boundary.**

Main error codes: `UNAUTHENTICATED` 401, `TOKEN_EXPIRED` 401, `FORBIDDEN` 403, `CUSTOMER_NOT_REGISTERED` 403, `PRECONDITION_FAILED` 409, `RATE_LIMITED` 429 (+`Retry-After`), `OTP_COOLDOWN` 429, `OTP_INVALID` 400, `OTP_EXPIRED` 400, `OTP_ATTEMPTS_EXHAUSTED` 423, `ACCOUNT_LOCKED` 423, `VALIDATION_FAILED` 422, `CUSTOMER_ALREADY_EXISTS` 409, `IDEMPOTENCY_KEY_REUSED` 422, `VERSION_CONFLICT` 412, `FIELD_LOCKED` 422, `KYC_IN_PROGRESS` 409, `ROUTE_NOT_FOUND` 404, `ROUTE_DISABLED` 503.

---

## 6. End-to-end sequence

```mermaid
sequenceDiagram
    autonumber
    actor C as Client (Postman)
    participant B as BFF
    participant R as Redis
    participant A as Auth
    participant S as Mock SMS
    participant CU as Customer
    participant K as KYC
    participant W as KYC worker
    participant CR as Mock CERSAI

    C->>B: POST /v1/auth/otp/send {mobile}
    B->>R: route lookup (cached) · RATE_LIMIT body.mobile (Lua sliding window)
    B->>A: POST /internal/auth/initiate (service token, X-Request-Id)
    A->>R: SET auth:otp:cooldown:{hash} NX EX 30
    A->>A: create challenge (HMAC hash, exp 5m, max 3)
    A->>S: send SMS
    A-->>B: {challengeId, expiresIn, resendAfter}
    B-->>C: 200 envelope
    C->>S: GET /dev/messages/latest?mobile= (dev profile only)
    C->>B: POST /v1/auth/otp/verify {mobile, challengeId, otp}
    B->>A: POST /internal/auth/verify
    A->>A: verify, create user+identity (first time), session, refresh token
    A-->>B: {accessToken(15m), refreshToken(30d), userId}
    B-->>C: 200 tokens

    C->>B: POST /v1/kyc/ckyc/initiate (Bearer)
    B->>B: verify JWT locally (cached JWKS) · session check (cache/introspect)
    B->>CU: GET /internal/customers/by-user/{userId}
    CU-->>B: 404
    B-->>C: 403 CUSTOMER_NOT_REGISTERED (rule CUSTOMER_STATUS_IN)

    C->>B: POST /v1/customers/register (Idempotency-Key)
    B->>CU: POST /internal/customers (X-User-Id)
    CU->>A: GET /internal/auth/users/{userId}/identities
    CU->>CU: validate, encrypt PAN/DOB, pan_hash unique, status REGISTERED + history
    CU-->>B: 201 profile (PAN masked, ETag)
    B->>R: evict bff:ctx:user:{userId} (post rule)
    B-->>C: 201

    C->>B: POST /v1/kyc/ckyc/initiate
    B->>CU: context (status REGISTERED) ✔
    B->>K: POST /internal/kyc/CKYC/initiate (X-Customer-Id)
    K->>K: tx: kyc_request IN_PROGRESS + steps + outbox(KYC_STARTED)
    K-->>B: 202 {kycRequestId, status IN_PROGRESS}
    B-->>C: 202
    K-)W: after-commit trigger (also picked up by poller)
    W->>CU: GET /internal/customers/{id}/kyc-profile (kyc-service only)
    W->>CR: search(PAN, DOB) [timeout, retry w/ backoff, circuit breaker]
    W->>CR: download(ckycNo)
    W->>W: match (name fuzzy ≥ threshold, DOB exact) → decide VERIFIED
    W->>W: tx: result + scores + effective status + outbox(KYC_VERIFIED + address)
    W->>CU: PUT /internal/customers/{id}/status (outbox relay, event_id)
    CU->>CU: KYC_PENDING→KYC_VERIFIED, store KYC address, lock fields, history

    loop poll
        C->>B: GET /v1/kyc/status
        B->>K: GET /internal/kyc/customers/{id}/latest
        K-->>C: IN_PROGRESS … then VERIFIED (+ match scores)
    end
    C->>B: GET /v1/customers/me
    B-->>C: status KYC_VERIFIED, addresses [CURRENT, KYC(source CKYC)]
```

**Consistency note.** The KYC result becomes visible as soon as the decision commits. The Customer status follows through the outbox, normally within milliseconds, and after an outage once Customer Service recovers. The Postman journey retries `GET /customers/me` (up to 5 times, 500 ms apart) rather than assuming the two happen at the same instant. The KYC status response includes `customerNotified: true|false` so this is visible.

---

## 7. Recommended structure

### 7.1 Repository
```
creditsea-lending-platform/
├── pom.xml                         # parent: Java & Spring Boot versions, plugin mgmt, modules
├── platform-commons/               # cross-cutting only (no domain)
├── bff-service/
├── auth-service/
├── customer-service/
├── kyc-service/
├── mocks/
│   ├── mock-sms-provider/
│   └── mock-cersai-registry/
├── infra/
│   ├── mysql/init/01-schemas-and-users.sql     # 4 schemas, 4 least-privilege users
│   └── redis/users.acl                         # per-service ACL key prefixes
├── postman/                        # 5 collections + environment
├── docs/                           # this note, ERDs, DDL exports, design note
├── scripts/run-e2e.sh              # Newman in Docker
├── Dockerfile                      # multi-stage; one builder, one runtime target per service
├── docker-compose.yml
├── .env.example
├── start.sh
└── stop.sh
```

### 7.2 Packages inside a service (Auth shown; the others follow the same layout)
```
com.creditsea.lending.auth
├── api/                    # @RestController (thin), request/response DTOs (records), API mappers
├── application/            # use-case services: OtpLoginService, TokenService, SessionService
├── domain/
│   ├── method/             # AuthMethod (interface), AuthMethodRegistry, MobileOtpAuthMethod
│   ├── policy/             # OtpPolicy, LockoutPolicy (pure Java, unit-tested without Spring)
│   ├── model/              # JPA entities + enums (pragmatic: no duplicate domain/persistence models)
│   └── event/              # audit event types
├── infrastructure/
│   ├── persistence/        # Spring Data repositories
│   ├── sms/                # SmsGateway port impl → Mock SMS client
│   ├── redis/              # cooldown store
│   └── crypto/             # JWT signer, JWKS publisher
└── config/                 # @ConfigurationProperties, security filter chain, clients
```
BFF-specific packages: `routing/` (RouteRegistry, RouteMatcher, compiled routes), `rules/` (RouteRule SPI plus one class per rule type), `context/` (TokenResolver, CustomerContextResolver), `proxy/` (DownstreamClient, AggregateExecutor), `ratelimit/` (Lua script, key strategies), `envelope/` (ResponseShaper, ErrorMapper), `admin/` (route CRUD and cache refresh).

**Trade-off:** JPA entities live in `domain.model` rather than being mirrored by separate persistence models. Business rules that need isolation (OTP policy, rule engine, name matcher, decision engine, status state machine) are plain Java classes with no framework dependencies. That gets the testability of clean architecture without doubling the mapping code.

---

## 8. Security architecture

### 8.1 Tokens
- **Access token:** a 15-minute RS256 JWT. Claims are `sub=userId`, `sid`, `amr=["mobile_otp"]`, `jti`, `iss`, `aud=creditsea-bff`. It contains **no PII**. The private key comes from an environment variable (PEM, base64); `kid` supports key rotation.
- **Refresh token:** opaque, 256-bit, stored hashed, 30-day expiry. **It rotates on every refresh**, and reuse revokes the session. Logout revokes the session and all its refresh tokens. Optional `{"scope":"ALL"}` logs out every device.

### 8.2 How the BFF validates tokens (choice and justification)
A **hybrid** approach:
1. **Local signature and expiry check** using the JWKS (cached in Redis for an hour, plus in memory). Forged or expired tokens are rejected with **no network call**, so Auth isn't overloaded by garbage traffic.
2. **Session-state check:** `bff:session:{sid}` is cached for at most 60 s (capped at the token's remaining life) and filled via `POST /internal/auth/introspect` on a cache miss. Logout passes through the BFF, so a post-phase rule **evicts the entry immediately**. Revocations that don't come through the BFF (lockout, admin action) take effect within 60 s or less.
- Pure introspection would mean one Auth call per request, making Auth a single point of failure. A pure JWT check couldn't revoke a session before its 15-minute expiry. The hybrid gets most of the benefit of each at a bounded cost.

### 8.3 Service-to-service authentication (choice and trade-off)
| Option | Pros | Cons |
|---|---|---|
| Shared static API key | Trivial | No caller identity; never expires; a leak compromises everything |
| **Signed short-lived service token** (chosen) | Caller identity (`iss`), audience binding, 60 s expiry, `jti`; per-endpoint caller allowlists; works with Postman (a pre-request script signs it) | Shared HMAC secrets per caller–callee pair; not transport encryption |
| mTLS | Strongest; encrypts and authenticates the transport | Certificate issuance and rotation in Compose; Postman needs client certs; most of the value comes from a service mesh in production |

Implementation: `X-Service-Token` is an HS256 JWT with `iss=<caller>`, `aud=<callee>`, `exp=now+60s`. Each callee holds a secret per allowed caller (from environment variables). Endpoint allowlists are annotations, for example `@InternalApi(callers = {"kyc-service"})` on `GET /internal/customers/{id}/kyc-profile`. The Postman environment includes an `evaluator` client secret, which is enabled only in the dev profile. **Production path:** mTLS via a mesh, keeping service tokens for authorization.

### 8.4 PII and data protection
- **Field-level encryption:** AES-256-GCM, random 96-bit IV, key-versioned ciphertext (`v1:` + base64(iv‖ct‖tag)) so keys can be rotated. Applied through JPA `AttributeConverter`s to PAN, DOB, mobile, KYC extracted data and provider payloads.
- **Blind indexes:** HMAC-SHA256 with a **separate key**, used for uniqueness and lookup (PAN, mobile).
- **Masking:** PAN `XXXXX1234X`, mobile `XXXXXX3210`. Responses use masked DTO fields. `toString()` on sensitive types is masked. A structured-log masking layer acts as a safety net (regexes for PAN and 10-digit mobiles). A unit test checks that no OTP, PAN or JWT pattern appears in captured logs.
- **Secrets:** all from environment variables (`.env`, with a committed `.env.example` holding dev-only values). Nothing is hard-coded in code or in `application.yml`.
- **SQL injection:** JPA and parameterised queries only. Rule params are JSON validated against typed records when the config loads. Invalid rules disable their route and are logged.
- **Input validation** at every boundary (Bean Validation). Request bodies are capped in size at the BFF.

### 8.5 Rate limiting
A **sliding-window log** (Redis ZSET, run as one atomic Lua script). A fixed window would allow 6 OTP sends in about 1 second around a window boundary when the limit is 3 per 10 minutes. The key is `bff:rl:{routeKey}:{keyType}:{sha256(value)}`, so no raw mobile numbers sit in Redis. `fail_mode` is a per-rule parameter: **closed** for OTP routes (SMS cost and abuse), **open** for read routes, so a Redis outage doesn't take reads down.

### 8.6 OTP and lockout rules (values in `auth_method_config.params`)
- 6 digits from `SecureRandom`; 5-minute expiry; 30-second resend cooldown, enforced atomically with Redis `SET NX EX`.
- A new OTP **supersedes** any pending challenge for the same identity.
- **Third wrong attempt:** the challenge locks and returns `423 OTP_ATTEMPTS_EXHAUSTED` (this is demo step 7's "locked").
- **Repeated exhaustion:** 2 exhausted challenges within 60 minutes trigger an identity lockout for 30 minutes (`423 ACCOUNT_LOCKED`). Each failure and each lockout is written to `auth_audit_events`.
- OTP comparison is constant-time.

---

## 9. Asynchronous KYC processing design

### 9.1 State machine
```mermaid
stateDiagram-v2
    [*] --> IN_PROGRESS: initiate (202)
    IN_PROGRESS --> VERIFIED: match passed
    IN_PROGRESS --> REJECTED: not found / name or DOB mismatch
    IN_PROGRESS --> FAILED: registry error/timeout after retries, circuit open
    VERIFIED --> [*]
    REJECTED --> [*]
    FAILED --> [*]
```
Customer status reaction: initiate → `KYC_PENDING`; VERIFIED → `KYC_VERIFIED`; REJECTED → `KYC_REJECTED` (a retry is allowed); FAILED → **revert to the previous status** (`REGISTERED` or `KYC_REJECTED`) with reason `KYC_TECHNICAL_FAILURE`, so the customer isn't stuck in KYC_PENDING. Every transition is recorded in history.

### 9.2 Execution model
- **Initiate:** one transaction writes `kyc_requests` (IN_PROGRESS, `next_run_at=now`), the planned `kyc_request_steps` and an `outbox(KYC_STARTED)` row, then returns 202. Idempotency: if a request is already active, the unique index returns `409 KYC_IN_PROGRESS` along with the existing ID.
- **Worker:** an after-commit hook submits the job to a virtual-thread executor for low latency. A `@Scheduled` poller (every 2 s) also claims due jobs with `SELECT … FOR UPDATE SKIP LOCKED`, which covers crashes, restarts and multiple instances. A lease (`locked_until`) recovers jobs abandoned mid-run.
- **Steps:** `SEARCH → DOWNLOAD → MATCH → DECIDE`. Each step records start and finish times, duration, attempts and error code. Every provider call is written to `kyc_provider_exchanges`, encrypted.
- **Resilience:** connect timeout 1 s, read timeout 3 s (from config). Retries cover timeouts, 5xx and connection errors only, with exponential backoff and jitter (300 ms, then 600 ms, then 1.2 s; 3 attempts). Search and download are read-only, so they're **safe to retry**. 4xx responses are never retried. A circuit breaker on the CERSAI client fails fast to FAILED when the registry is down.
- **Notify:** a decision transaction writes `outbox(KYC_VERIFIED|REJECTED|FAILED)`. The payload includes the KYC address for VERIFIED. The outbox relay delivers events **in order per customer**, with backoff, and Customer Service deduplicates by `event_id`.

### 9.3 Matching
Names are normalised (uppercase, accents and punctuation stripped, honorifics such as MR, MRS, SHRI and SMT removed, whitespace collapsed). The score is the maximum of Jaro-Winkler, token-sort and token-set similarity, with initials handled (`R K VERMA` ≈ `RAHUL KUMAR VERMA`). The default threshold is `0.85` (`kyc_type_configs.params.nameMatchThreshold`). DOB must match exactly. Gender is scored for information only. All scores, thresholds and algorithm names are stored in `kyc_match_results`.

### 9.4 Mock CERSAI scenarios (draft; finalised in Phase 6)
The scenario is selected by the **first digit of the PAN's numeric block**, so every run can use a fresh, unique PAN. Fixed examples are listed too.

| Digit | Example PAN | Registry behaviour | Expected decision |
|---|---|---|---|
| 1 | `ABCPV1234K` | Found: *Rahul Kumar Verma*, DOB 1990-05-15, 14-digit CKYC number, 2 addresses | VERIFIED (register with that name and DOB) |
| 2 | `ABCPN2345L` | Not found | REJECTED `CKYC_NOT_FOUND` |
| 3 | `ABCPM3456M` | Found, name *Suresh Iyer* | REJECTED `NAME_MISMATCH` |
| 4 | `ABCPD4567N` | Found, DOB 1985-01-01 | REJECTED `DOB_MISMATCH` |
| 5 | `ABCPT5678P` | Sleeps 10 s (longer than the 3 s client timeout) | FAILED `REGISTRY_TIMEOUT` after retries |
| 6 | `ABCPR6789Q` | 503 for the first 2 calls, then found | VERIFIED (demonstrates retry and backoff) |
| 7 | `ABCPE7890R` | Always 500 | FAILED `REGISTRY_ERROR` |

Test mobiles: the journey generates a random `98xxxxxxxx` number on each run, so rate limits and lockouts never collide between runs. Fixed numbers for manual tests are documented in the README.

---

## 10. Development roadmap

| Phase | Output | Verifiable here? |
|---|---|---|
| 1 | This document | ✔ |
| 2 | Parent POM, modules, `platform-commons` (envelope, correlation, crypto, service token, masking, error handling), Dockerfile, compose skeleton (MySQL and Redis with init scripts) | Compiles **once Maven Central is allowed** |
| 3 | Full DDL as Flyway `V1__…` per service, ER diagrams, table rationale | SQL reviewed; runs on MySQL in Phase 9 / your machine |
| 4 | Auth Service + unit tests (OTP policy, lockout, token rotation) + `*IT` | Units ✔ (with Maven) · IT on your machine |
| 5 | Customer Service + tests (validators, state machine, idempotency, locking, masking) | Same |
| 6 | KYC Service + both mocks + tests (matcher, decision engine, workflow retries, outbox) | Same |
| 7 | BFF + tests (route matcher, each rule, rate-limit script, envelope/error mapping, aggregation) | Same |
| 8 | Integration wiring, internal auth allowlists, correlation end to end, `/v1/home`, admin route API | — |
| 9 | Compose with networks, health checks and ACLs; `start.sh` / `stop.sh`; Newman runner | Your machine |
| 10 | 5 Postman collections + environment (auto-capture of OTP, tokens, IDs, ETag, KYC id) | Your machine |
| 11 | Cross-service negative paths, coverage gaps, log-hygiene test | Partly |
| 12 | README, 1–2 page design note, Redis key table, test data, DPDP/RBI note | ✔ |

### Redis keys (preview of the README table)
| Key | Type | TTL |
|---|---|---|
| `bff:routes:snapshot` / `bff:routes:version` | string (JSON) / counter | 10 min / none · pub/sub channel `bff:routes:invalidate` |
| `bff:jwks` | string | 1 h |
| `bff:session:{sid}` | hash | ≤ 60 s |
| `bff:ctx:user:{userId}` | hash (customerId, status) | 30 s, evicted after register and initiate |
| `bff:rl:{routeKey}:{keyType}:{hash}` | ZSET | rule window |
| `auth:otp:cooldown:{type}:{identityHash}` | string | 30 s |

### Ports (host bindings)
BFF `8080` (public) · Auth `8081` · Customer `8082` · KYC `8083` · Mock SMS `8091` · Mock CERSAI `8092` · MySQL `3307→3306` · Redis `6380→6379`. All except the BFF are bound to `127.0.0.1`. The non-default MySQL and Redis ports avoid clashing with local installs.

---

## 11. Decisions needing your approval

| # | Decision | Recommendation | Alternative |
|---|---|---|---|
| D1 | Java version | **Java 21 LTS** (the only JDK I can compile with here) | Java 25 LTS ("latest stable" per the PDF); a one-line switch, but I couldn't compile it here |
| D2 | Spring Boot | **4.1.x** (3.x is out of open-source support) | 3.5.x, as the prompt specified |
| D3 | Service-to-service auth | **Signed short-lived service tokens** | Static per-service API keys (simpler for Postman, weaker) |
| D4 | KYC → Customer | **Outbox plus internal API relay** | Kafka/RabbitMQ (another container and more moving parts) |
| D5 | BFF engine | **Spring MVC on virtual threads with a custom proxy and rule engine** (Spring Cloud Gateway's route model doesn't fit DB-driven rules or customer-state preconditions, and WebFlux adds complexity without benefit here) | Spring Cloud Gateway with a custom `RouteDefinitionLocator` |
| D6 | PATCH concurrency | **`If-Match` required** (428 if missing, 412 on mismatch) | Optional `If-Match`, with `@Version` still preventing in-flight races |
| D7 | Git | **One commit or more per phase** in this repo (PDF deliverable #7) | No commits; you commit yourself |
