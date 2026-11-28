# Design note — CreditSea Lending Platform

*About two pages. Details, diagrams and commands are in the [README](../README.md); the full
reasoning per phase in [01-phase-1-architecture.md](01-phase-1-architecture.md) and
[02-database-design.md](02-database-design.md).*

## 1. Service boundaries

Boundaries follow **ownership of data and decisions**, and each is enforced by infrastructure, not
convention: one MySQL schema and user per service (cross-schema queries fail on grants), one Redis
ACL user per key prefix, internal ports never public, and every internal endpoint checks a signed
caller identity against an allowlist.

- **Auth** owns *who someone is*: identities, challenges, sessions, tokens. It knows nothing about borrowers.
- **Customer** owns *the borrower*: profile, encrypted PII, lifecycle status. It records KYC outcomes but never decides them.
- **KYC** owns *verification*: attempts, steps, provider exchanges, scores, decisions. It asks Customer to change status; it never writes it.
- **BFF** owns *the public contract*: routes, rules, context resolution, response shape. It holds no domain rules.

The one shared library carries only cross-cutting code (service tokens, crypto, errors, logging),
because duplicating security code is a worse risk than a compile-time dependency.

## 2. BFF routing and rule engine

The BFF is a single catch-all controller over a **route table loaded from `bff_db`**:
`routes` (method, path pattern, PROXY or AGGREGATE, timeout, enabled) → `route_targets`
(service, path template with `{customerId}`-style variables, injected body fields, retry,
required/optional) → `route_rules` (type, phase, order, JSON params) → `error_mappings`.

- **Rules are strategies.** `RouteRule<P>` has a type name, allowed phases, a `parse(JsonNode) → P`
  that validates parameters, and `apply(exchange, P)`. Today: `AUTH_REQUIRED`,
  `CUSTOMER_STATUS_IN`, `RATE_LIMIT`, `EVICT_SESSION_CACHE`, `EVICT_CUSTOMER_CONTEXT`. A new rule
  is one bean; the compiler discovers it.
- **Compile, then serve.** Config is compiled into an immutable table: patterns sorted by
  specificity, rule parameters parsed once, and safety checks applied (unknown rule, bad
  parameters, customer rules before authentication, caller variables without authentication).
  A broken route is taken out of service (`503 ROUTE_MISCONFIGURED`) instead of failing open; the
  others keep working.
- **Caching and invalidation.** The compiled table lives in memory. A fingerprint query (row counts
  and latest `updated_at` per table) runs every 5 s, so even hand-written SQL goes live; the admin
  API reloads at once and broadcasts on Redis pub/sub to every instance; the last good config is
  snapshotted in Redis for cold starts without MySQL. Token context (JWKS, session state ≤ 60 s)
  and customer context (30 s) are cached with explicit eviction rules, and a refusal is always
  re-checked against the source of truth so stale cache never causes a wrong rejection.
- **Context is lazy.** A route that needs neither the user nor the customer never calls Auth or
  Customer; the customer lookup happens once per request, only if a rule or template asks.

The live demo in the brief — publishing `GET /v1/kyc/history` — is one SQL script or one admin call.

## 3. Extensible authentication

The core flow (pick the method by `authType`, create the user and identity on first success, start
a session, issue tokens, audit) is shared. A method implements `AuthMethod` — `initiate` and
`verify` — and has a row in `auth_method_config` whose JSON `params` hold its policy (OTP length,
TTL, attempts, cooldown, lockout). Identities are typed (`MOBILE`, later `EMAIL`, `OIDC_SUBJECT`,
`AADHAAR_REF`) and blind-indexed, so a user can link several.

**Adding email OTP:** an `EmailOtpAuthMethod` bean (reusing the OTP generator, hasher and lockout
service) plus an email sender; one `auth_method_config` row; two BFF route rows that inject
`authType: EMAIL_OTP` and rate-limit on `body.email`. No table changes and no change to existing
classes — the schema test already inserts an email identity and an MPIN credential to prove it.

## 4. Extensible KYC

The platform runs everything around a verification: creating the attempt (one active per customer,
enforced by a unique index), leasing it to a worker, loading identity data, recording each step and
every provider exchange (encrypted), persisting match scores and the decision, and notifying
Customer through the outbox. A `KycWorkflow` only declares its steps and runs them, returning an
outcome. Provider calls go through `ResilientProviderCaller` (retries, circuit breaker, exchange
recording). Thresholds, provider and resilience settings are data in `kyc_type_configs`, versioned,
optionally per partner.

**Adding DigiLocker:** enable its `kyc_types` row, add a `kyc_type_configs` row, write a
`DigiLockerWorkflow` bean (steps e.g. `CONSENT`, `FETCH`, `MATCH`, `DECIDE`) and add a BFF route.
**Adding a second CKYC provider:** a client with the same calls and a config row naming it; the
switch, per partner if needed, is a config change.

## 5. Synchronous versus asynchronous

| Interaction | Style | Why |
|---|---|---|
| Client → BFF → service | sync, per-route deadline | the user is waiting; errors must map to a clear response |
| Customer → Auth (verified mobile at registration) | sync | Auth is the source of truth; keeps PII out of tokens |
| KYC initiate | async: 202, then poll | registry latency plus retries can take seconds |
| KYC → Customer (status, KYC address) | transactional outbox → internal API, at-least-once, ordered per customer, de-duplicated by `event_id` | the decision and the notification commit together and survive a Customer outage |

A broker would be the next step at scale; the relay is one class to replace with a publisher.

## 6. Resilience strategy

Timeouts everywhere (route deadline, per-service connect/read); retries only where safe (GET
targets once, registry calls three times with exponential backoff and jitter); a circuit breaker
per provider; graceful degradation in aggregates (optional parts become `null` with a warning);
technical failures (`FAILED`) kept distinct from business rejections so the customer can retry;
leases so a crashed worker's attempt is resumed; idempotency keys, ETags and unique indexes so
retries cannot duplicate or overwrite; rate limits that fail closed for OTP and open for reads.

## 7. Trade-offs taken

- **Custom gateway instead of Spring Cloud Gateway** — the brief wants DB-driven routes, rules and
  aggregation with our envelope; a small gateway on virtual threads is easier to reason about and
  test than bending SCG's config model.
- **Hybrid token validation** — local JWKS checks stop forged and expired tokens without a network
  call; cached introspection gives revocation within 60 s (immediate for BFF logout) without making
  Auth a per-request dependency.
- **HMAC service tokens, not mTLS** — caller identity, audience binding and per-endpoint allowlists
  at low cost and usable from Postman; mTLS through a mesh is the production complement.
- **Polling for config changes** — triggers need SUPER with binlog on and CDC is heavy; a 5 s
  fingerprint plus pub/sub is simple and observable.
- **DB-leased jobs instead of a queue** — no extra infrastructure, restart-safe, inspectable with SQL.

## 8. DPDP Act and RBI digital lending

In place: data minimisation per service, tokens without PII, field encryption with versioned keys,
blind indexes, masking in responses and logs, audit trails, per-attribute KYC explainability.
Needed for production: purpose-wise consent records with withdrawal; retention schedules (KYC
records at least five years after the relationship ends) with crypto-shredding after; data
principal rights (access, correction, grievance); keys in a KMS; Indian-region hosting and backups;
breach notification runbook; and, from the Digital Lending Directions, the Key Fact Statement,
direct disbursal/repayment between borrower and regulated entity, cooling-off period and
grievance-officer disclosure.

## 9. With another week

OpenTelemetry tracing and per-route/provider metrics with alerts on breaker state and outbox lag;
KMS-backed key rotation with re-encryption; a consent service; an admin console with config diff
and rollback from the audit table; revocation push from Auth to the BFF; a second auth method and
a second KYC type end to end; consumer-driven contract tests between BFF config and internal APIs;
load tests for the rate limiter and KYC workers; Helm charts with mTLS.
