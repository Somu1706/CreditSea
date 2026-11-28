# CreditSea Lending Platform — Microservices

Borrower onboarding for a digital lending app: **mobile-OTP sign-in → borrower registration → CKYC
verification**, built as four Spring Boot microservices behind a **configuration-driven BFF**.

```
./start.sh            # build and start everything (needs only Docker)
scripts/run-e2e.sh    # run all five Postman collections with Newman (378 assertions)
./stop.sh             # stop and delete all data
```

| | |
|---|---|
| Public API | `http://localhost:8080` — Swagger UI at `/swagger-ui.html` |
| Design note (1–2 pages) | [`docs/03-design-note.md`](docs/03-design-note.md) |
| Architecture (Phase 1) | [`docs/01-phase-1-architecture.md`](docs/01-phase-1-architecture.md) |
| Database design and ERDs | [`docs/02-database-design.md`](docs/02-database-design.md), DDL in [`docs/ddl/`](docs/ddl) |
| Postman | [`postman/`](postman) — 5 collections + 2 environments |

---

## Contents

1. [Overview](#1-overview)
2. [Architecture](#2-architecture)
3. [Technology stack](#3-technology-stack)
4. [Service responsibilities](#4-service-responsibilities)
5. [Database design](#5-database-design)
6. [API documentation](#6-api-documentation)
7. [Setup and Docker commands](#7-setup-and-docker-commands)
8. [Environment variables](#8-environment-variables)
9. [Connecting to MySQL and Redis](#9-connecting-to-mysql-and-redis)
10. [Redis key patterns and TTLs](#10-redis-key-patterns-and-ttls)
11. [Test PANs and mobile numbers](#11-test-pans-and-mobile-numbers)
12. [End-to-end execution](#12-end-to-end-execution)
13. [Postman instructions](#13-postman-instructions)
14. [Tests](#14-tests)
15. [Security considerations](#15-security-considerations)
16. [Resilience strategy](#16-resilience-strategy)
17. [Adding an authentication method](#17-adding-an-authentication-method)
18. [Adding a KYC type or provider](#18-adding-a-kyc-type-or-provider)
19. [DPDP Act and RBI digital lending considerations](#19-dpdp-act-and-rbi-digital-lending-considerations)
20. [Design trade-offs](#20-design-trade-offs)
21. [Assumptions and limitations](#21-assumptions-and-limitations)
22. [With another week](#22-with-another-week)
23. [Repository layout](#23-repository-layout)

---

## 1. Overview

A client talks only to the **BFF**. The BFF has no per-endpoint code: every public API is a row in
`bff_db.routes` with its targets, ordered rules (authentication, customer-status preconditions,
rate limits, cache evictions) and error mappings. Adding, disabling or re-timing an API is a data
change that is live on every BFF instance within seconds, without a redeploy.

Behind it:

- **Auth Service** — pluggable authentication methods (mobile OTP implemented), RS256 access tokens,
  rotating refresh tokens with reuse detection, lockouts, an audit trail.
- **Customer Service** — borrower profile with encrypted PII, lifecycle status as a state machine,
  idempotent registration, optimistic locking.
- **KYC Service** — asynchronous, pluggable verification workflows (CKYC implemented) with retries,
  a circuit breaker, a full step and provider-exchange trail, and a transactional outbox to tell
  Customer Service the result.
- **Mock SMS provider** and **mock CERSAI registry** stand in for the external systems, with
  deterministic scenarios (timeouts, mismatches, transient failures) selected by the test data.

Every phase was committed separately (`git log`).

**Deliberate deviations from the brief** (reasons in [Phase 1, §0](docs/01-phase-1-architecture.md#0-changes-from-the-implementation-prompt-and-why)):
Spring Boot **4.1** instead of 3.x (3.5's open-source support ended in June 2026), and two extra
containers for the mock external systems (the four microservices are exactly the four asked for).

## 2. Architecture

```mermaid
flowchart TB
    client["Mobile / web client"]
    subgraph edge["Docker network: edge"]
        bff["<b>BFF</b> :8080<br/>DB-driven routes · rule engine · token resolution<br/>rate limits · aggregation · response envelope"]
    end
    subgraph backend["Docker network: backend (host ports bound to 127.0.0.1 only)"]
        auth["<b>Auth</b> :8081<br/>AuthMethod strategies · JWT/JWKS · sessions"]
        cust["<b>Customer</b> :8082<br/>profile · lifecycle · encrypted PII"]
        kyc["<b>KYC</b> :8083<br/>KycWorkflow strategies · async worker · outbox"]
        sms["Mock SMS :8091"]
        cersai["Mock CERSAI :8092"]
        mysql[("MySQL 8.4<br/>bff_db · auth_db · customer_db · kyc_db<br/>one user per schema")]
        redis[("Redis 7.4<br/>ACL users bff (~bff:*) · auth (~auth:*)")]
    end
    client -- "Bearer access token" --> bff
    bff -- "X-Service-Token" --> auth
    bff -- "X-Service-Token" --> cust
    bff -- "X-Service-Token" --> kyc
    auth -- "send OTP" --> sms
    cust -- "verified mobile" --> auth
    kyc -- "kyc-profile (unmasked, KYC only)" --> cust
    kyc -. "status + KYC address<br/>(outbox, at-least-once)" .-> cust
    kyc -- "search / download<br/>retry · circuit breaker" --> cersai
    bff --- mysql & redis
    auth --- mysql & redis
    cust --- mysql
    kyc --- mysql
```

Boundaries are enforced, not only agreed: each service has its own MySQL user with grants on its
own schema only, its own Redis ACL user limited to its key prefix, and only the BFF's port is
published on all interfaces. Internal endpoints reject calls without a valid service token and
check the caller against a per-endpoint allowlist.

### The main flow

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant B as BFF
    participant A as Auth
    participant U as Customer
    participant K as KYC
    participant R as CERSAI (mock)
    C->>B: POST /v1/auth/otp/send {mobile}
    B->>B: RATE_LIMIT (per mobile, per IP)
    B->>A: POST /internal/auth/initiate (+authType from route config)
    A-->>C: OTP by SMS (mock)
    C->>B: POST /v1/auth/otp/verify
    B->>A: /internal/auth/verify
    A-->>B: access token (RS256, 15 min) + refresh token (30 days)
    C->>B: POST /v1/customers/register (Bearer)
    B->>B: AUTH_REQUIRED: JWKS check + cached introspection
    B->>U: POST /internal/customers (X-User-Id)
    U->>A: verified mobile of the user
    C->>B: POST /v1/kyc/ckyc/initiate
    B->>B: CUSTOMER_STATUS_IN [REGISTERED, KYC_REJECTED]
    B->>K: /internal/kyc/ckyc/initiate (X-Customer-Id)
    K-->>C: 202 {kycRequestId}
    K->>K: worker leases the attempt
    K->>R: search → download (retries, breaker)
    K->>K: match name (≥ 0.85) and DOB, decide
    K->>U: outbox: status KYC_VERIFIED + KYC address
    C->>B: GET /v1/kyc/status (poll) → VERIFIED
```

## 3. Technology stack

| Area | Choice |
|---|---|
| Language / runtime | Java 21 (virtual threads on) |
| Framework | Spring Boot 4.1.3 (Spring Framework 7, Spring Security 7, Spring Data JPA / Hibernate 7) |
| Data | MySQL 8.4, Flyway 12 (per-service migrations), Redis 7.4 |
| Tokens | Nimbus JOSE + JWT: RS256 access tokens with JWKS, HS256 service tokens |
| Resilience | Resilience4j circuit breaker, own retry with exponential backoff and jitter |
| JSON / logging | Jackson 3, structured JSON logs with a masking formatter |
| API docs | springdoc (Swagger UI) over a curated OpenAPI 3.1 contract |
| Tests | JUnit 6 (Jupiter), Mockito, AssertJ, Testcontainers 2 (real MySQL and Redis) |
| Packaging | Multi-stage Dockerfile (Maven runs inside Docker), Docker Compose |
| API testing | Postman collections, Newman (run in Docker) |

## 4. Service responsibilities

| Service | Owns | Does not |
|---|---|---|
| **BFF** (`bff_db`) | Public API surface; route, rule and error-mapping configuration; token → user → customer context; rate limits; aggregation; envelope | Hold business rules or domain data |
| **Auth** (`auth_db`) | Users, identities (blind-indexed), OTP challenges, lockouts, sessions, refresh tokens, signing keys, auth audit | Know about customers or KYC |
| **Customer** (`customer_db`) | Borrower profile (PAN, DOB, mobile encrypted), addresses with history, lifecycle status + history, idempotency records | Verify documents — it records the KYC outcome it is told |
| **KYC** (`kyc_db`) | KYC types and per-partner provider config, attempts, steps, provider exchanges, match scores, decisions, extracted data, outbox | Change the customer's status itself — it asks Customer Service |
| `platform-commons` | Cross-cutting only: problem responses, request-id propagation, service-token signing/verification, AES-GCM + HMAC crypto, masking, log formatter, internal HTTP client | Contain domain logic |

## 5. Database design

Database per service, enforced by MySQL grants. Highlights (full ERDs, every table's purpose and
the verification queries are in [`docs/02-database-design.md`](docs/02-database-design.md)):

- **IDs** are UUIDv7 (`CHAR(36)`, time-ordered so inserts stay index-friendly); timestamps are `DATETIME(3)` in UTC.
- **PII** (PAN, DOB, mobile, provider payloads) is AES-256-GCM encrypted with a key version prefix;
  uniqueness and lookups use **HMAC blind indexes** (`pan_hash`, `mobile_hash`) with UNIQUE indexes.
- **"At most one active X"** rules (one pending OTP per identity, one running KYC attempt per
  customer, one active address of each type) are **unique indexes on generated columns**, so the
  database enforces them even under races.
- **Optimistic locking** (`version`) on customers; **status history** and **address history** are append-only.
- **KYC audit trail**: `kyc_requests` → `kyc_request_steps` (status, attempts, duration, error) →
  `kyc_provider_exchanges` (encrypted request/response, latency, outcome) → `kyc_match_results`
  (attribute, algorithm, score, threshold) → `kyc_decisions`.
- **Outbox** (`kyc_outbox_events`) with ordered, at-least-once delivery; Customer Service
  deduplicates by `event_id`.
- **BFF config**: `downstream_services`, `routes`, `route_targets`, `route_rules`, `error_mappings`,
  `route_config_audit`. Downstream base URLs come from environment variables via Flyway placeholders.

## 6. API documentation

**Swagger UI:** `http://localhost:8080/swagger-ui.html` (source:
[`public-api.yaml`](bff-service/src/main/resources/static/openapi/public-api.yaml)).

### Public APIs (BFF)

| Method | Path | Route key | Pre-rules | Notes |
|---|---|---|---|---|
| POST | `/v1/auth/otp/send` | `auth.otp.send` | rate limit 3/mobile/10 min, 100/IP/10 min (fail closed) | `authType` injected by config |
| POST | `/v1/auth/otp/verify` | `auth.otp.verify` | rate limit 10/mobile/10 min | returns tokens |
| POST | `/v1/auth/token/refresh` | `auth.token.refresh` | rate limit 30/IP/10 min (fail open) | rotation, reuse detection |
| POST | `/v1/auth/logout` | `auth.logout` | auth | post-rule evicts the session cache |
| POST | `/v1/customers/register` | `customer.register` | auth, 10/user/h | `Idempotency-Key` supported |
| GET | `/v1/customers/me` | `customer.me.get` | auth, registered | `ETag` |
| PATCH | `/v1/customers/me` | `customer.me.update` | auth, registered | `If-Match` required |
| POST | `/v1/kyc/ckyc/initiate` | `kyc.ckyc.initiate` | auth, status ∈ {REGISTERED, KYC_REJECTED}, 5/customer/h | 202 + `kycRequestId` |
| GET | `/v1/kyc/status` | `kyc.status` | auth, registered | latest attempt, steps, scores |
| GET | `/v1/home` | `home` (AGGREGATE) | auth, registered | profile (required) + KYC (optional) in parallel |
| GET | `/v1/customers/me/addresses` | `customer.addresses` | — | **seeded disabled** → `503 ROUTE_DISABLED` |
| GET | `/v1/kyc/history` | — | — | not seeded: added live (see §12) |

### Response envelope

```json
{ "success": false,
  "data": null,
  "error": { "code": "OTP_INVALID", "message": "The OTP is incorrect.",
             "details": [], "context": { "remainingAttempts": 2 } },
  "meta":  { "requestId": "01a2231d-…", "timestamp": "2026-11-28T17:04:02Z",
             "route": "auth.otp.verify", "warnings": [] } }
```

Clients branch on `error.code`. Field errors are in `details[{field, message}]`. Internal error
details never pass through (a downstream 500 becomes `502 DOWNSTREAM_ERROR`). Send `X-Request-Id`
to pick the correlation id; it is echoed back and appears in every service's logs.

**Gateway codes:** `ROUTE_NOT_FOUND` 404 · `METHOD_NOT_ALLOWED` 405 · `ROUTE_DISABLED` /
`ROUTE_MISCONFIGURED` 503 · `UNAUTHENTICATED` / `TOKEN_EXPIRED` / `SESSION_REVOKED` 401 ·
`CUSTOMER_NOT_REGISTERED` 403 · `CUSTOMER_STATUS_NOT_ALLOWED` 409 · `RATE_LIMITED` 429 ·
`PAYLOAD_TOO_LARGE` 413 · `DOWNSTREAM_TIMEOUT` 504 · `DOWNSTREAM_UNAVAILABLE` 503 · `DOWNSTREAM_ERROR` 502.
Service codes (e.g. `OTP_COOLDOWN`, `OTP_ATTEMPTS_EXHAUSTED`, `ACCOUNT_LOCKED`, `PAN_ALREADY_REGISTERED`,
`FIELD_LOCKED`, `VERSION_CONFLICT`, `KYC_IN_PROGRESS`) pass through; `error_mappings` can rename them
(e.g. `KYC_NOT_FOUND` → `KYC_NOT_STARTED`).

### Internal APIs

All need `X-Service-Token` (see §15). Internal services answer with RFC 9457 problem details plus a `code`.

| Service | Endpoint | Allowed callers |
|---|---|---|
| Auth | `POST /internal/auth/initiate`, `/verify`, `/refresh`, `/logout`, `/introspect` | bff |
| Auth | `GET /internal/auth/users/{userId}/identities` | customer-service |
| Auth | `GET /.well-known/jwks.json` | public |
| Auth (dev profile) | `POST /internal/dev/auth/challenges/{id}/expire`, `POST /internal/dev/auth/tokens/expired` | evaluator only — test hooks |
| Customer | `POST /internal/customers`, `GET /{id}`, `GET /by-user/{userId}`, `PATCH /{id}`, `GET /{id}/addresses`, `GET /{id}/status-history` | bff (`GET /{id}` also kyc-service) |
| Customer | `GET /internal/customers/{id}/kyc-profile` (unmasked), `PUT /internal/customers/{id}/status` | kyc-service |
| KYC | `POST /internal/kyc/{type}/initiate`, `GET /customers/{id}/latest`, `GET /customers/{id}/requests`, `GET /requests/{id}` | bff |
| BFF | `GET/POST /internal/admin/routes`, `PATCH/DELETE /internal/admin/routes/{key}`, `POST /internal/admin/routes/cache/refresh`, `GET …/cache` | admin-console (prod) · evaluator (dev) |

In the `dev` profile the **evaluator** client is a superuser on every internal API, so Postman can call them.

## 7. Setup and Docker commands

**Prerequisite:** Docker with Compose v2 (Docker Desktop or Engine). Nothing else — Maven and the
JDK run inside the image build. Free host ports: 8080–8083, 8091–8092, 3307, 6380.

```bash
./start.sh                 # copies .env.example → .env on first run, builds, starts, waits for health
./stop.sh                  # docker compose down --volumes
```

The first build downloads Maven dependencies (a few minutes); later builds use a cache mount.

| Task | Command |
|---|---|
| Status / health | `docker compose ps` |
| Logs of one service | `docker compose logs -f bff-service` |
| Rebuild one service | `docker compose up -d --build kyc-service` |
| Restart without losing data | `docker compose restart` |
| Stop, keep data | `docker compose down` |
| Run all Postman collections | `scripts/run-e2e.sh` (or `scripts/run-e2e.sh 5` for the journey only) |
| Check logs contain no PII/secrets | `scripts/check-log-hygiene.sh` |
| Run the Maven test suite (needs JDK 21 + Docker) | `mvn verify` |

Containers run as a non-root user, report readiness from their own dependencies (DB, Redis), and
start in dependency order (`depends_on: service_healthy`).

## 8. Environment variables

All secrets come from the environment; nothing secret is in code or `application.yml`.
[`.env.example`](.env.example) holds **development-only** values and is copied to `.env` by `start.sh`.

| Variable(s) | Used by | Purpose |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | all | `dev` enables the evaluator client, test hooks and the mock SMS inbox. Never in production. |
| `*_HOST_PORT` | compose | Host ports (BFF on all interfaces, the rest on 127.0.0.1) |
| `MYSQL_ROOT_PASSWORD`, `{BFF,AUTH,CUSTOMER,KYC}_DB_USER/PASSWORD` | MySQL, services | One least-privilege user per schema |
| `EVALUATOR_DB_USER/PASSWORD` | MySQL | Read-only user across the four schemas |
| `BFF_REDIS_PASSWORD`, `AUTH_REDIS_PASSWORD`, `REDIS_ADMIN_PASSWORD` | Redis, services | ACL users `bff`, `auth`, `admin` |
| `SVC_SECRET_{BFF,AUTH,CUSTOMER,KYC}` | services | HMAC secrets of service tokens (≥ 32 bytes) |
| `SVC_SECRET_EVALUATOR` | services (dev), Postman | Lets Postman mint service tokens |
| `{AUTH,CUSTOMER,KYC}_ENC_KEY_V1` | services | AES-256 field-encryption key, version 1 (base64, 32 bytes) |
| `{AUTH,CUSTOMER,KYC}_BLIND_INDEX_KEY` | services | HMAC key for blind indexes (separate from the encryption key) |
| `AUTH_OTP_PEPPER` | Auth | OTPs are stored as HMAC(pepper, challengeId:otp) |
| `AUTH_JWT_PRIVATE_KEY` | Auth | RS256 key, PKCS#8 PEM base64; empty in dev = ephemeral key generated at start |
| `SMS_API_KEY`, `CERSAI_API_KEY` | Auth / KYC, mocks | Provider credentials |
| `AUTH_SERVICE_URL`, `CUSTOMER_SERVICE_URL`, `KYC_SERVICE_URL`, `SMS_URL`, `CERSAI_URL` | services | Set in `docker-compose.yml` |

## 9. Connecting to MySQL and Redis

| | Value |
|---|---|
| **MySQL** host / port | `localhost:3307` (container `mysql:3306`) |
| Schemas | `bff_db`, `auth_db`, `customer_db`, `kyc_db` |
| Read-only user | `evaluator` / `EVALUATOR_DB_PASSWORD` from `.env` |
| Service users | `bff_svc`, `auth_svc`, `customer_svc`, `kyc_svc` — each can reach only its own schema |
| Shell | `docker compose exec mysql mysql -uevaluator -p"$EVALUATOR_DB_PASSWORD" kyc_db` |
| **Redis** host / port | `localhost:6380` (container `redis:6379`) |
| Users | `bff` (`~bff:*`), `auth` (`~auth:*`), `admin` (all, for inspection) |
| Shell | `docker compose exec redis redis-cli --user admin --pass "$REDIS_ADMIN_PASSWORD"` |

Useful queries:

```sql
-- the route table the BFF serves
SELECT route_key, http_method, path_pattern, mode, enabled FROM bff_db.routes ORDER BY route_key;
-- a KYC attempt's trail
SELECT r.status, r.decision_reason, s.step_name, s.status, s.attempts, s.duration_ms
  FROM kyc_db.kyc_requests r JOIN kyc_db.kyc_request_steps s ON s.request_id = r.id
 ORDER BY r.created_at DESC, s.seq LIMIT 8;
-- PII is ciphertext at rest
SELECT pan_enc, pan_hash, pan_masked FROM customer_db.customers LIMIT 1;
```

## 10. Redis key patterns and TTLs

| Key | Owner | Value | TTL |
|---|---|---|---|
| `bff:routes:snapshot` | BFF | last good compiled route config (used if MySQL is down at start) | 10 min |
| `bff:routes:invalidate` (pub/sub channel) | BFF | "reload now" to every instance | — |
| `bff:jwks` | BFF | Auth's public keys | 1 h (refetched on unknown `kid`) |
| `bff:session:{sessionId}` | BFF | `A:{userId}` or `REVOKED` from introspection | ≤ 60 s, never past token expiry; evicted on logout |
| `bff:ctx:user:{userId}` | BFF | `{customerId}:{status}` or `NONE` | 30 s; evicted after register / KYC initiate; re-read before any refusal |
| `bff:rl:{routeKey}:{keyType}:{sha256(value)}` | BFF | sliding-window log (sorted set) | the rule's window |
| `auth:otp:cooldown:{authType}:{identityHash}` | Auth | resend cooldown marker (`SET NX EX`) | 30 s |

Values that identify a person (mobile, user) appear in keys only as hashes or opaque UUIDs.

## 11. Test PANs and mobile numbers

**Mobiles:** any 10-digit number starting with 6–9 (`+91`, `91`, `0` prefixes and spaces are
accepted). `9000000000` makes the mock SMS provider fail (→ `502 SMS_DELIVERY_FAILED`). Read the OTP from
`GET http://localhost:8091/dev/messages/latest?mobile=<number>` (dev profile only — OTPs are never logged).

**PANs:** format `AAAAA9999A` with a valid 4th character (`P` for individuals). The mock CERSAI
registry chooses its behaviour from the **6th character** (first digit), so any PAN with that digit
behaves the same and every run can use a fresh, unique PAN. The registry's record is
**Rahul Kumar Verma, born 1990-05-15, male**.

| 6th char | Example | Registry behaviour | KYC result |
|---|---|---|---|
| `1` | `ABCPV1234K` | record found and matches | **VERIFIED**, KYC address stored |
| `2` | `ABCPV2234K` | no record | REJECTED `CKYC_NOT_FOUND` |
| `3` | `ABCPV3234K` | record under another name | REJECTED `NAME_MISMATCH` |
| `4` | `ABCPV4234K` | different date of birth | REJECTED `DOB_MISMATCH` |
| `5` | `ABCPV5234K` | search never answers in time | FAILED `REGISTRY_TIMEOUT` after 3 attempts; customer back to REGISTERED |
| `6` | `ABCPV6234K` | 503 twice, then found | VERIFIED (SEARCH shows 3 attempts) |
| `7` | `ABCPV7234K` | 500 every time | FAILED `REGISTRY_ERROR` |
| `0`, `8`, `9` | | treated as not found | REJECTED |

Register with a different name (e.g. "Rahul Sharma") and a `1` PAN to see a fuzzy-name rejection
(score ≈ 0.84 < 0.85). Invalid PAN: `ABCDE12345`. Invalid DOB: under 18 or over 65.

## 12. End-to-end execution

**Automated:** `scripts/run-e2e.sh 5` runs the assignment's journey and every negative case
(see §13). **By hand with curl** (needs `jq`; on a second run use another mobile and PAN, since a
PAN can be registered once and OTPs have a 30 s resend cooldown):

```bash
B=http://localhost:8080; M=9876543210
CH=$(curl -s -XPOST $B/v1/auth/otp/send -H 'Content-Type: application/json' -d "{\"mobile\":\"$M\"}" | jq -r .data.challengeId)
OTP=$(curl -s "http://localhost:8091/dev/messages/latest?mobile=$M" | jq -r .otp)
AT=$(curl -s -XPOST $B/v1/auth/otp/verify -H 'Content-Type: application/json' \
      -d "{\"mobile\":\"$M\",\"challengeId\":\"$CH\",\"otp\":\"$OTP\"}" | jq -r .data.accessToken)
H="Authorization: Bearer $AT"

curl -s -XPOST $B/v1/kyc/ckyc/initiate -H "$H" | jq .error            # CUSTOMER_NOT_REGISTERED
curl -s -XPOST $B/v1/customers/register -H "$H" -H 'Content-Type: application/json' -d '{
  "fullName":"Rahul Kumar Verma","dateOfBirth":"1990-05-15","gender":"MALE",
  "email":"rahul@example.com","pan":"ABCPV1234K",
  "currentAddress":{"line1":"12 MG Road","city":"Bengaluru","state":"Karnataka","pincode":"560001"}}' | jq .data.status
curl -s -XPOST $B/v1/kyc/ckyc/initiate -H "$H" | jq .data.kycRequestId
sleep 3; curl -s $B/v1/kyc/status -H "$H" | jq '.data | {effectiveStatus, steps: .latest.steps, scores: .latest.matchScores}'
curl -s $B/v1/customers/me -H "$H" | jq '.data | {status, addresses}'  # KYC_VERIFIED, CURRENT + KYC address
```

**Publishing an API live (no redeploy):**

```bash
docker compose exec -T mysql mysql -ubff_svc -p"$(grep ^BFF_DB_PASSWORD .env | cut -d= -f2)" bff_db \
  < scripts/sql/add-kyc-history-route.sql
sleep 5; curl -s $B/v1/kyc/history -H "$H" | jq .        # served: change detected by fingerprint polling
```

The same is possible through the admin API (`POST /internal/admin/routes`, in collection 1), which
also audits the change and reloads every instance at once. Disabling a route:
`PATCH /internal/admin/routes/customer.me.get {"enabled": false}` → `503 ROUTE_DISABLED` immediately.

## 13. Postman instructions

1. Start the stack (`./start.sh`).
2. In Postman, **Import** everything in [`postman/`](postman): five collections and the environment
   **CreditSea — local (Docker Compose)**. Select that environment.
3. Run a collection with the **Collection Runner** (in order, no delay needed). Each collection is
   self-contained and generates fresh mobiles and PANs, so it can be re-run.

| # | Collection | Covers |
|---|---|---|
| 1 | BFF Public APIs | every public route, ETag / If-Match, gateway errors, correlation id, refresh-token reuse, **live route administration** (publish `/v1/kyc/history`, enable/disable a route, refresh), logout |
| 2 | Auth Service Internal APIs | initiate / verify / introspect / refresh / reuse detection / logout / identities / JWKS, unsupported method, service-token rejection |
| 3 | Customer Service Internal APIs | idempotent registration, validation, optimistic locking, address history, status state machine with event de-duplication, field locking, access control |
| 4 | KYC Service Internal APIs | initiate, one-active-attempt rule, polling, step trail, outbox effect on the customer, unsupported type, access control |
| 5 | Complete End-to-End Journey | the 13-step journey, then all negative cases: wrong OTP ×3, OTP resend in cooldown, OTP rate limit, expired OTP, expired access token, invalid PAN, invalid DOB, duplicate registration, PAN not found, name mismatch, registry timeout, disabled route, unauthorized internal access |

**Nothing is copied by hand.** Scripts capture `otp`, `accessToken`, `refreshToken`, `userId`,
`sessionId`, `customerId`, `kycRequestId` and `etag` into the environment; KYC status requests
repeat themselves until the attempt is final. Internal collections mint a 60-second HS256 service
token in a collection pre-request script from `evaluatorSecret` (dev only).

Expired OTPs and access tokens cannot be waited for in a test run, so the Auth Service has two
**dev-profile-only** hooks (evaluator-only) that move an OTP's expiry into the past and mint an
expired copy of an access token. They do not exist in a non-dev profile.

**Newman, without installing anything:** `scripts/run-e2e.sh` runs the collections in a
`postman/newman` container on the stack's network (environment **CreditSea — inside Docker
network**); JUnit reports go to `postman/results/`. Last run: 378 assertions, 0 failures.

## 14. Tests

230 automated tests; integration tests run against real MySQL 8.4 and Redis 7.4 in Testcontainers.

| Module | Unit | Integration (`*IT`) |
|---|---|---|
| platform-commons | 43 — crypto, blind index, masking, service tokens, log formatter | |
| auth-service | 21 — OTP policy, hashing, mobile parsing, token rounding | 17 — full OTP flow, lockout, refresh reuse, schema |
| customer-service | 29 — PAN rules, age limits, state machine, mapping | 18 — idempotency, If-Match, field locks, events, schema |
| kyc-service | 22 — name matcher, CKYC workflow decisions, retries, breaker | 15 — async flow against a stub registry, outbox, lease, schema |
| bff-service | 23 — route matching, config validation, rule params, error mapping | 28 — real routing table against HTTP stubs: auth, rate limits, aggregation, live config changes, admin API, schema |
| mocks | 14 — scenarios and API keys | |

```bash
mvn verify            # all (Docker needed for *IT)
mvn test              # unit tests only
```

## 15. Security considerations

- **User authentication.** Access tokens are RS256 JWTs (15 min) carrying no PII (`sub`, `sid`,
  `amr`, `jti`). The BFF verifies signature, issuer, audience and expiry locally with the JWKS, then
  checks the session is still active through Auth's introspection, cached ≤ 60 s. Logout is
  immediate; other revocations (refresh-token reuse, lockout) take effect within 60 s.
- **Refresh tokens** are opaque 256-bit values stored as hashes, rotated on every use; a reused
  one revokes the whole session (theft detection).
- **OTP.** `SecureRandom`, stored as HMAC(pepper, challengeId:otp), constant-time comparison,
  5-minute life, 3 attempts under a row lock, 30 s resend cooldown, a new OTP supersedes the old,
  2 exhausted challenges in an hour lock the identity for 30 minutes. Every event is audited.
- **Service-to-service.** Each call carries a 60-second HS256 token (`iss` = caller, `aud` = callee,
  `jti`); each endpoint declares its permitted callers (`@InternalApi`), deny by default. User
  tokens never travel past the BFF; the BFF forwards identity as `X-User-Id` / `X-Customer-Id`
  headers only on authenticated calls. Production path: mTLS through a mesh, keeping these tokens
  for authorization.
- **PII.** PAN, DOB, mobile and provider payloads are encrypted (AES-256-GCM, versioned keys);
  uniqueness via HMAC blind indexes with a separate key; PAN and mobile are masked in every
  response except the KYC-only `kyc-profile` endpoint. Logs are JSON with a masking formatter as a
  safety net; `scripts/check-log-hygiene.sh` confirms no PAN, mobile, OTP, email or token is logged.
- **Abuse controls.** Sliding-window rate limits per mobile / IP / user / customer (keys hashed);
  OTP routes fail closed if Redis is down, read routes fail open. Request bodies capped at 1 MB.
- **Least privilege.** Per-schema MySQL users, per-prefix Redis ACLs (no dangerous commands),
  non-root containers, internal ports bound to 127.0.0.1, no stack traces or internal messages in
  responses, validation at every boundary, parameterised SQL only.
- **Configuration safety.** Invalid route rules take only that route out of service
  (`ROUTE_MISCONFIGURED`) instead of failing open; every config change is audited.

## 16. Resilience strategy

| Concern | Mechanism |
|---|---|
| Slow downstreams | Per-route deadline (e.g. 3 s) and per-service connect/read timeouts; `504 DOWNSTREAM_TIMEOUT` |
| Transient failures | GET targets retried once (configurable, GET only — never non-idempotent calls); CERSAI calls retried 3× with exponential backoff and jitter |
| Failing provider | Per-provider circuit breaker (opens at 75 % failures of the last 20 calls, min 10; 15 s open), so a dead registry fails fast instead of piling up |
| Partial outages | AGGREGATE routes mark targets required/optional: `/v1/home` still answers with the profile and `meta.warnings: ["kyc_unavailable"]` if KYC is down |
| Long work | KYC is asynchronous: 202 + polling; workers claim attempts with a compare-and-set lease (2 min) so a crashed worker's attempt is picked up again |
| Cross-service consistency | Transactional outbox (decision and notification in one commit), relay with `SKIP LOCKED`, ordered per customer, retried with backoff; Customer Service de-duplicates by `event_id` |
| Technical vs business failure | Registry timeouts/errors end as `FAILED` (customer returns to REGISTERED and may retry), never as a rejection |
| Config store outage | The BFF keeps serving its last route table; at startup it can load the Redis snapshot |
| Idempotency | `Idempotency-Key` on registration; ETag/If-Match on updates; one active KYC attempt per customer enforced by a unique index |
| Health | Readiness includes each service's own DB/Redis; Compose starts services in dependency order |

## 17. Adding an authentication method

Example: email OTP.

1. Implement `AuthMethod` (`auth-service/.../domain/method/AuthMethod.java`) as a Spring bean:
   `authType()` = `EMAIL_OTP`, `initiate()` sends the code, `verify()` checks it and returns
   `Verified(identityType, value, …)` or `Rejected(code, context)`. Reuse `OtpGenerator`,
   `OtpHasher`, `LockoutService`; add an `EmailGateway` like `SmsGateway`.
2. Insert a row in `auth_method_config` (`EMAIL_OTP`, identity type `EMAIL`, params JSON for
   length / TTL / attempts / cooldown / lockout) with a Flyway migration.
3. Publish it: BFF route rows `/v1/auth/email-otp/send` and `/verify` targeting
   `/internal/auth/initiate` and `/verify` with `injected_fields = {"authType": "EMAIL_OTP"}`
   and a `RATE_LIMIT` rule keyed on `body.email`.

Nothing else changes: users, identities (a user can link several), sessions, tokens, lockouts
and audit are shared. MPIN, biometric (device-bound key challenge) or SSO follow the same shape.

## 18. Adding a KYC type or provider

**New type** (e.g. DigiLocker — already a disabled row in `kyc_types`):

1. Implement `KycWorkflow`: `kycType()`, `stepNames()` (recorded per attempt), `run(KycJob)`
   returning a `WorkflowOutcome`. Use `ResilientProviderCaller` for provider calls (retries,
   circuit breaker, exchange recording come for free) and `NameMatcher` for matching.
2. Enable the type in `kyc_types` and add a `kyc_type_configs` row (provider code, thresholds,
   retry/breaker settings), optionally per partner (`partner_code`, sent as `X-Partner-Code`).
3. Add a BFF route `POST /v1/kyc/digilocker/initiate` → `/internal/kyc/DIGILOCKER/initiate` with
   the same rules as CKYC.

Attempt lifecycle, leasing, step tracking, decisions, the outbox and the status API are shared.

**New provider for an existing type** (e.g. a second CKYC vendor): a client implementing the
same search/download calls and a `kyc_type_configs` row with its `provider_code`; switching
vendors, or per-partner vendors, is a config change.

## 19. DPDP Act and RBI digital lending considerations

What is in place, and what a production rollout would add:

- **Purpose limitation and minimisation (DPDP).** Each service holds only what it needs; tokens
  carry no PII; the unmasked KYC profile is reachable by one caller. *Next:* a consent record per
  purpose (KYC, credit bureau, marketing) with versioned notices, checked before each processing
  step, and consent withdrawal that stops processing.
- **Security safeguards (DPDP §8(5)).** Encryption at rest per field, blind indexes, masking,
  audit trails for auth and KYC, log hygiene checks. *Next:* keys in a KMS/HSM with rotation and
  re-encryption jobs (ciphertexts are already key-versioned), TLS everywhere, DB-level encryption.
- **Retention and erasure.** *Next:* retention schedules per table (RBI KYC Master Direction
  requires KYC records for at least 5 years after the relationship ends) with crypto-shredding
  when the period lapses; data-principal rights (access, correction, grievance) through the BFF.
- **Breach readiness.** Correlated, masked logs and audit tables support investigation. *Next:*
  alerting plus a notification runbook (CERT-In within 6 hours; the Data Protection Board and
  affected users without delay, with the detailed report the DPDP Rules require within 72 hours).
- **Data localisation (RBI).** Deploy and back up in Indian regions only.
- **RBI Digital Lending Directions 2025.** KYC follows the KYC Master Direction (CKYC search and
  download with customer consent). *Next:* Key Fact Statement before sanction, loans disbursed
  and repaid only between the borrower's and the regulated entity's accounts, cooling-off period,
  grievance officer details in the app, LSP/DLA disclosure, and an audit trail of every lending
  decision.
- **Explainability.** KYC decisions keep each attribute's score and threshold, so a rejection can
  be explained and re-checked.

## 20. Design trade-offs

| Decision | Chosen | Alternative and why not |
|---|---|---|
| BFF implementation | Custom gateway on Spring MVC + virtual threads, config in MySQL | Spring Cloud Gateway: its routes are code/YAML, the brief wants DB-driven routes, rules and aggregation with our envelope; blocking code on virtual threads is simpler to read and test |
| Config change detection | Fingerprint polling (5 s) + Redis pub/sub + admin refresh | MySQL triggers need SUPER with binlog on; CDC (Debezium) is heavy for one table set |
| Token validation | Local JWKS check + cached introspection | Pure introspection makes Auth a per-request dependency; pure JWT cannot revoke |
| Service auth | Short-lived HMAC service tokens with caller allowlists | mTLS is stronger but needs a PKI and is awkward in Postman; recommended in production via a mesh |
| KYC → Customer | Transactional outbox + internal API | Broker (Kafka/RabbitMQ) adds an operational component for one event stream; the relay is one class to swap |
| Async KYC execution | DB-leased jobs polled by workers | A queue would add infrastructure; the DB lease survives restarts and is observable |
| Name matching | Token-set Jaro-Winkler (`JARO_WINKLER_TOKEN_SET_V1`), threshold 0.85 | Exact match rejects word-order and spacing differences; whole-string similarity accepted different surnames (measured) |
| Shared library | `platform-commons` for cross-cutting code only | Copying security/crypto code per service invites drift |

## 21. Assumptions and limitations

- One lending partner (`DEFAULT`). Per-partner KYC configuration exists in the schema and the KYC internal API accepts `X-Partner-Code`, but the BFF does not forward it: in production the partner would come from the client app's registration, not from a header the user controls.
- The OTP sender, CERSAI and their behaviours are mocks; real CERSAI uses a different protocol (SFTP/XML batches or an API via a KRA) which would live behind `CersaiClient`.
- In the dev profile the Auth Service generates its RS256 key at start, so tokens do not survive an Auth restart; production supplies `AUTH_JWT_PRIVATE_KEY` (and could publish several keys for rotation).
- Revocations not made through the BFF reach the BFF within the 60 s session cache TTL.
- Customer context is cached 30 s; refusals are always re-checked against Customer Service, but a permitted call could see a status up to 30 s old (downstream services enforce their own rules too).
- Internal services are reachable on 127.0.0.1 for evaluation; in production they would not be published at all.
- No TLS inside Compose; terminate TLS at a load balancer in front of the BFF.
- The `dev` profile (evaluator superuser, test hooks, SMS inbox) must never be enabled in production; nothing in the non-dev configuration references it.

## 22. With another week

1. **Observability:** OpenTelemetry tracing across services (the request id is already propagated), RED metrics per route and provider, dashboards and alerts on breaker state and outbox lag.
2. **Key management:** KMS-backed keys, scheduled rotation with background re-encryption, JWKS with two active keys.
3. **Consent and data-principal rights** service (DPDP), retention jobs with crypto-shredding.
4. **Admin console** for routes with validation preview, diff and rollback using `route_config_audit`.
5. **Revocation push:** Auth publishes revocations so the BFF evicts session entries immediately.
6. **Second auth method** (email OTP or MPIN) and **second KYC type** (DigiLocker) to prove the extension points end to end.
7. **Contract tests** (consumer-driven) between the BFF config and the internal APIs; load tests for the rate limiter and the KYC worker.
8. **Kubernetes manifests / Helm**, mTLS via a mesh, horizontal scaling of KYC workers (leasing already supports it).

## 23. Repository layout

```
├── start.sh / stop.sh / docker-compose.yml / Dockerfile / .env.example
├── platform-commons/        cross-cutting library (security, crypto, errors, logging, HTTP client)
├── auth-service/            api · application · domain (AuthMethod, OTP) · infrastructure (jwt, sms, redis, persistence)
├── customer-service/        api · application · domain (status machine, PAN) · infrastructure
├── kyc-service/             api · application (workflow engine, CKYC, outbox) · domain (matching) · infrastructure
├── bff-service/             gateway · routing · rules · context · proxy · admin · envelope
├── mocks/                   mock-sms-provider, mock-cersai-registry
├── infra/mysql/init/        schema and user creation
├── postman/                 5 collections, 2 environments
├── scripts/                 run-e2e.sh, check-log-hygiene.sh, sql/add-kyc-history-route.sql
└── docs/                    phase 1 architecture, database design + DDL, design note
```

Each service follows Controller → Service → Repository: controllers only map HTTP to application
services; domain rules live in the domain package; persistence and external clients in infrastructure.
