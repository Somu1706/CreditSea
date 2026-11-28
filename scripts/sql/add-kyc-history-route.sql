-- Live demonstration: publish GET /v1/kyc/history without redeploying the BFF.
--
--   docker compose exec -T mysql mysql -u"$BFF_DB_USER" -p"$BFF_DB_PASSWORD" bff_db < scripts/sql/add-kyc-history-route.sql
--
-- Then either call POST /internal/admin/routes/cache/refresh on the BFF or wait for its next
-- configuration check; the route answers without a restart.
-- (Exercised by BffSchemaMigrationIT, so this script is known to run.)

INSERT INTO routes (id, route_key, http_method, path_pattern, timeout_ms, description)
VALUES (UUID(), 'kyc.history', 'GET', '/v1/kyc/history', 3000, 'All KYC attempts of the signed-in customer');

INSERT INTO route_targets (id, route_id, service_code, http_method, path_template, retry_attempts, forward_body)
SELECT UUID(), id, 'KYC', 'GET', '/internal/kyc/customers/{customerId}/requests', 1, FALSE
FROM routes WHERE route_key = 'kyc.history';

INSERT INTO route_rules (id, route_id, rule_type, phase, execution_order, params)
SELECT UUID(), id, 'AUTH_REQUIRED', 'PRE', 1, JSON_OBJECT()
FROM routes WHERE route_key = 'kyc.history';

INSERT INTO route_rules (id, route_id, rule_type, phase, execution_order, params)
SELECT UUID(), id, 'CUSTOMER_STATUS_IN', 'PRE', 2,
       JSON_OBJECT('allowed', JSON_ARRAY('REGISTERED', 'KYC_PENDING', 'KYC_VERIFIED', 'KYC_REJECTED'))
FROM routes WHERE route_key = 'kyc.history';
