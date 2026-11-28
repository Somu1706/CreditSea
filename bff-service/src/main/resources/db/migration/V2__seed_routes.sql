-- =====================================================================================
-- Public API configuration at launch.
--
-- Not seeded on purpose: GET /v1/kyc/history. The evaluation adds it live (one routes row and
-- one route_targets row) to show a new public API going live without a BFF redeploy.
--
-- Rule parameters:
--   AUTH_REQUIRED          {}
--   CUSTOMER_STATUS_IN     {"allowed": [statuses]}  (no customer yet = CUSTOMER_NOT_REGISTERED)
--   RATE_LIMIT             {"key": "ip" | "user" | "customer" | "body.<field>",
--                           "limit": n, "windowSeconds": s, "failMode": "OPEN" | "CLOSED"}
--   EVICT_CUSTOMER_CONTEXT {}  (POST: refresh cached customer status after it may have changed)
--   EVICT_SESSION_CACHE    {}  (POST: forget a session immediately after logout)
-- =====================================================================================

INSERT INTO downstream_services (code, base_url, audience, connect_timeout_ms, default_timeout_ms) VALUES
    ('AUTH',     '${auth_service_url}',     'auth-service',     1000, 3000),
    ('CUSTOMER', '${customer_service_url}', 'customer-service', 1000, 3000),
    ('KYC',      '${kyc_service_url}',      'kyc-service',      1000, 3000);

-- ---------- Routes ----------
INSERT INTO routes (id, route_key, http_method, path_pattern, mode, timeout_ms, priority, enabled, description) VALUES
    ('01936f4e-0000-7000-8000-0000000a0001', 'auth.otp.send',      'POST',  '/v1/auth/otp/send',        'PROXY',     5000, 100, TRUE,  'Send a login OTP to a mobile number'),
    ('01936f4e-0000-7000-8000-0000000a0002', 'auth.otp.verify',    'POST',  '/v1/auth/otp/verify',      'PROXY',     3000, 100, TRUE,  'Verify the OTP and issue access and refresh tokens'),
    ('01936f4e-0000-7000-8000-0000000a0003', 'auth.token.refresh', 'POST',  '/v1/auth/token/refresh',   'PROXY',     3000, 100, TRUE,  'Rotate the refresh token and issue a new access token'),
    ('01936f4e-0000-7000-8000-0000000a0004', 'auth.logout',        'POST',  '/v1/auth/logout',          'PROXY',     3000, 100, TRUE,  'Revoke the current session'),
    ('01936f4e-0000-7000-8000-0000000a0005', 'customer.register',  'POST',  '/v1/customers/register',   'PROXY',     5000, 100, TRUE,  'Register the signed-in user as a borrower'),
    ('01936f4e-0000-7000-8000-0000000a0006', 'customer.me.get',    'GET',   '/v1/customers/me',         'PROXY',     3000, 100, TRUE,  'Fetch the borrower profile'),
    ('01936f4e-0000-7000-8000-0000000a0007', 'customer.me.update', 'PATCH', '/v1/customers/me',         'PROXY',     3000, 100, TRUE,  'Update editable profile fields'),
    ('01936f4e-0000-7000-8000-0000000a0008', 'kyc.ckyc.initiate',  'POST',  '/v1/kyc/ckyc/initiate',    'PROXY',     3000, 100, TRUE,  'Start a CKYC verification (asynchronous)'),
    ('01936f4e-0000-7000-8000-0000000a0009', 'kyc.status',         'GET',   '/v1/kyc/status',           'PROXY',     3000, 100, TRUE,  'Latest KYC attempt and effective result'),
    ('01936f4e-0000-7000-8000-0000000a000a', 'home',               'GET',   '/v1/home',                 'AGGREGATE', 4000, 100, TRUE,  'Profile and KYC status in one response'),
    ('01936f4e-0000-7000-8000-0000000a000b', 'customer.addresses', 'GET',   '/v1/customers/me/addresses', 'PROXY',   3000, 100, FALSE, 'All addresses (seeded disabled: demonstrates ROUTE_DISABLED)');

-- ---------- Targets ----------
INSERT INTO route_targets (id, route_id, target_order, service_code, http_method, path_template, response_key, required, retry_attempts, forward_body, injected_fields) VALUES
    ('01936f4e-0000-7000-8000-0000000b0001', '01936f4e-0000-7000-8000-0000000a0001', 1, 'AUTH',     'POST',  '/internal/auth/initiate',                    NULL,      TRUE,  0, TRUE,  JSON_OBJECT('authType', 'MOBILE_OTP')),
    ('01936f4e-0000-7000-8000-0000000b0002', '01936f4e-0000-7000-8000-0000000a0002', 1, 'AUTH',     'POST',  '/internal/auth/verify',                      NULL,      TRUE,  0, TRUE,  JSON_OBJECT('authType', 'MOBILE_OTP')),
    ('01936f4e-0000-7000-8000-0000000b0003', '01936f4e-0000-7000-8000-0000000a0003', 1, 'AUTH',     'POST',  '/internal/auth/refresh',                     NULL,      TRUE,  0, TRUE,  NULL),
    ('01936f4e-0000-7000-8000-0000000b0004', '01936f4e-0000-7000-8000-0000000a0004', 1, 'AUTH',     'POST',  '/internal/auth/logout',                      NULL,      TRUE,  0, TRUE,  NULL),
    ('01936f4e-0000-7000-8000-0000000b0005', '01936f4e-0000-7000-8000-0000000a0005', 1, 'CUSTOMER', 'POST',  '/internal/customers',                        NULL,      TRUE,  0, TRUE,  NULL),
    ('01936f4e-0000-7000-8000-0000000b0006', '01936f4e-0000-7000-8000-0000000a0006', 1, 'CUSTOMER', 'GET',   '/internal/customers/{customerId}',           NULL,      TRUE,  1, FALSE, NULL),
    ('01936f4e-0000-7000-8000-0000000b0007', '01936f4e-0000-7000-8000-0000000a0007', 1, 'CUSTOMER', 'PATCH', '/internal/customers/{customerId}',           NULL,      TRUE,  0, TRUE,  NULL),
    ('01936f4e-0000-7000-8000-0000000b0008', '01936f4e-0000-7000-8000-0000000a0008', 1, 'KYC',      'POST',  '/internal/kyc/ckyc/initiate',                NULL,      TRUE,  0, TRUE,  NULL),
    ('01936f4e-0000-7000-8000-0000000b0009', '01936f4e-0000-7000-8000-0000000a0009', 1, 'KYC',      'GET',   '/internal/kyc/customers/{customerId}/latest', NULL,     TRUE,  1, FALSE, NULL),
    ('01936f4e-0000-7000-8000-0000000b000a', '01936f4e-0000-7000-8000-0000000a000a', 1, 'CUSTOMER', 'GET',   '/internal/customers/{customerId}',           'profile', TRUE,  1, FALSE, NULL),
    ('01936f4e-0000-7000-8000-0000000b000b', '01936f4e-0000-7000-8000-0000000a000a', 2, 'KYC',      'GET',   '/internal/kyc/customers/{customerId}/latest', 'kyc',    FALSE, 1, FALSE, NULL),
    ('01936f4e-0000-7000-8000-0000000b000c', '01936f4e-0000-7000-8000-0000000a000b', 1, 'CUSTOMER', 'GET',   '/internal/customers/{customerId}/addresses', NULL,      TRUE,  1, FALSE, NULL);

-- ---------- Rules ----------
INSERT INTO route_rules (id, route_id, rule_type, phase, execution_order, params) VALUES
    -- OTP send: the assignment's example limit (3 per mobile per 10 minutes) plus a per-IP cap.
    -- Fail CLOSED: if Redis is down, refuse to send SMS rather than allow unlimited sends.
    ('01936f4e-0000-7000-8000-0000000c0001', '01936f4e-0000-7000-8000-0000000a0001', 'RATE_LIMIT', 'PRE', 1,
        JSON_OBJECT('key', 'body.mobile', 'limit', 3,  'windowSeconds', 600, 'failMode', 'CLOSED')),
    ('01936f4e-0000-7000-8000-0000000c0002', '01936f4e-0000-7000-8000-0000000a0001', 'RATE_LIMIT', 'PRE', 2,
        JSON_OBJECT('key', 'ip',          'limit', 100, 'windowSeconds', 600, 'failMode', 'CLOSED')),

    ('01936f4e-0000-7000-8000-0000000c0003', '01936f4e-0000-7000-8000-0000000a0002', 'RATE_LIMIT', 'PRE', 1,
        JSON_OBJECT('key', 'body.mobile', 'limit', 10, 'windowSeconds', 600, 'failMode', 'CLOSED')),

    ('01936f4e-0000-7000-8000-0000000c0004', '01936f4e-0000-7000-8000-0000000a0003', 'RATE_LIMIT', 'PRE', 1,
        JSON_OBJECT('key', 'ip',          'limit', 30, 'windowSeconds', 600, 'failMode', 'OPEN')),

    ('01936f4e-0000-7000-8000-0000000c0005', '01936f4e-0000-7000-8000-0000000a0004', 'AUTH_REQUIRED',       'PRE',  1, JSON_OBJECT()),
    ('01936f4e-0000-7000-8000-0000000c0006', '01936f4e-0000-7000-8000-0000000a0004', 'EVICT_SESSION_CACHE', 'POST', 1, JSON_OBJECT()),

    ('01936f4e-0000-7000-8000-0000000c0007', '01936f4e-0000-7000-8000-0000000a0005', 'AUTH_REQUIRED',          'PRE',  1, JSON_OBJECT()),
    ('01936f4e-0000-7000-8000-0000000c0008', '01936f4e-0000-7000-8000-0000000a0005', 'RATE_LIMIT',             'PRE',  2,
        JSON_OBJECT('key', 'user', 'limit', 10, 'windowSeconds', 3600, 'failMode', 'OPEN')),
    ('01936f4e-0000-7000-8000-0000000c0009', '01936f4e-0000-7000-8000-0000000a0005', 'EVICT_CUSTOMER_CONTEXT', 'POST', 1, JSON_OBJECT()),

    ('01936f4e-0000-7000-8000-0000000c000a', '01936f4e-0000-7000-8000-0000000a0006', 'AUTH_REQUIRED',      'PRE', 1, JSON_OBJECT()),
    ('01936f4e-0000-7000-8000-0000000c000b', '01936f4e-0000-7000-8000-0000000a0006', 'CUSTOMER_STATUS_IN', 'PRE', 2,
        JSON_OBJECT('allowed', JSON_ARRAY('REGISTERED', 'KYC_PENDING', 'KYC_VERIFIED', 'KYC_REJECTED'))),

    ('01936f4e-0000-7000-8000-0000000c000c', '01936f4e-0000-7000-8000-0000000a0007', 'AUTH_REQUIRED',      'PRE', 1, JSON_OBJECT()),
    ('01936f4e-0000-7000-8000-0000000c000d', '01936f4e-0000-7000-8000-0000000a0007', 'CUSTOMER_STATUS_IN', 'PRE', 2,
        JSON_OBJECT('allowed', JSON_ARRAY('REGISTERED', 'KYC_PENDING', 'KYC_VERIFIED', 'KYC_REJECTED'))),

    -- CKYC may start only for a registered customer, or retry after a rejection.
    ('01936f4e-0000-7000-8000-0000000c000e', '01936f4e-0000-7000-8000-0000000a0008', 'AUTH_REQUIRED',          'PRE',  1, JSON_OBJECT()),
    ('01936f4e-0000-7000-8000-0000000c000f', '01936f4e-0000-7000-8000-0000000a0008', 'CUSTOMER_STATUS_IN',     'PRE',  2,
        JSON_OBJECT('allowed', JSON_ARRAY('REGISTERED', 'KYC_REJECTED'))),
    ('01936f4e-0000-7000-8000-0000000c0010', '01936f4e-0000-7000-8000-0000000a0008', 'RATE_LIMIT',             'PRE',  3,
        JSON_OBJECT('key', 'customer', 'limit', 5, 'windowSeconds', 3600, 'failMode', 'OPEN')),
    ('01936f4e-0000-7000-8000-0000000c0011', '01936f4e-0000-7000-8000-0000000a0008', 'EVICT_CUSTOMER_CONTEXT', 'POST', 1, JSON_OBJECT()),

    ('01936f4e-0000-7000-8000-0000000c0012', '01936f4e-0000-7000-8000-0000000a0009', 'AUTH_REQUIRED',      'PRE', 1, JSON_OBJECT()),
    ('01936f4e-0000-7000-8000-0000000c0013', '01936f4e-0000-7000-8000-0000000a0009', 'CUSTOMER_STATUS_IN', 'PRE', 2,
        JSON_OBJECT('allowed', JSON_ARRAY('REGISTERED', 'KYC_PENDING', 'KYC_VERIFIED', 'KYC_REJECTED'))),

    ('01936f4e-0000-7000-8000-0000000c0014', '01936f4e-0000-7000-8000-0000000a000a', 'AUTH_REQUIRED',      'PRE', 1, JSON_OBJECT()),
    ('01936f4e-0000-7000-8000-0000000c0015', '01936f4e-0000-7000-8000-0000000a000a', 'CUSTOMER_STATUS_IN', 'PRE', 2,
        JSON_OBJECT('allowed', JSON_ARRAY('REGISTERED', 'KYC_PENDING', 'KYC_VERIFIED', 'KYC_REJECTED'))),

    ('01936f4e-0000-7000-8000-0000000c0016', '01936f4e-0000-7000-8000-0000000a000b', 'AUTH_REQUIRED',      'PRE', 1, JSON_OBJECT()),
    ('01936f4e-0000-7000-8000-0000000c0017', '01936f4e-0000-7000-8000-0000000a000b', 'CUSTOMER_STATUS_IN', 'PRE', 2,
        JSON_OBJECT('allowed', JSON_ARRAY('REGISTERED', 'KYC_PENDING', 'KYC_VERIFIED', 'KYC_REJECTED')));

-- ---------- Error mappings ----------
INSERT INTO error_mappings (id, service_code, downstream_code, public_code, http_status, public_message) VALUES
    -- A failed service-to-service handshake is our fault, not the client's: never a 401/403 to the app.
    ('01936f4e-0000-7000-8000-0000000d0001', '*',        'UNAUTHENTICATED_SERVICE', 'DOWNSTREAM_ERROR',        502, 'A dependent service failed. Please try again.'),
    ('01936f4e-0000-7000-8000-0000000d0002', '*',        'FORBIDDEN_CALLER',        'DOWNSTREAM_ERROR',        502, 'A dependent service failed. Please try again.'),
    ('01936f4e-0000-7000-8000-0000000d0003', 'CUSTOMER', 'CUSTOMER_NOT_FOUND',      'CUSTOMER_NOT_REGISTERED', 403, 'Complete registration first.'),
    ('01936f4e-0000-7000-8000-0000000d0004', 'KYC',      'KYC_NOT_FOUND',           'KYC_NOT_STARTED',         404, 'No KYC verification has been started yet.');
