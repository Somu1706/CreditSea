-- KYC types the platform is designed for. Only CKYC is implemented and enabled; the rest are
-- catalogued (disabled) to show that a new type is data plus a workflow bean, not a schema change.
INSERT INTO kyc_types (code, display_name, description, enabled) VALUES
    ('CKYC',                'Central KYC (CERSAI)',  'Search and download the KYC record from the CERSAI central registry', TRUE),
    ('OKYC',                'Aadhaar Offline e-KYC', 'Aadhaar paperless offline e-KYC (OTP-based XML download)',            FALSE),
    ('AADHAAR_OFFLINE_XML', 'Aadhaar Offline XML',   'Customer-uploaded Aadhaar offline XML with share code',                FALSE),
    ('DIGILOCKER',          'DigiLocker',            'Documents fetched from DigiLocker with customer consent',              FALSE),
    ('VIDEO_KYC',           'Video KYC (V-CIP)',     'RBI video-based customer identification process',                      FALSE),
    ('PAN_VERIFICATION',    'PAN Verification',      'PAN status and name check against the income-tax database',           FALSE);

-- CKYC configuration for every lender (partner_code DEFAULT), provider = the mock CERSAI registry.
INSERT INTO kyc_type_configs (id, kyc_type, partner_code, provider_code, params, config_version, active)
VALUES ('01936f4e-0000-7000-8000-00000000c001', 'CKYC', 'DEFAULT', 'MOCK_CERSAI',
        JSON_OBJECT(
            'nameMatchThreshold', 0.85,        -- fuzzy name score needed to pass (0..1)
            'dobMustMatchExactly', TRUE,
            'retry', JSON_OBJECT('maxAttempts', 3, 'initialDelayMs', 300, 'multiplier', 2.0, 'jitterMs', 100),
            -- opens only when most recent registry calls fail: 75% of the last 20, once at least 10 were made
            'circuitBreaker', JSON_OBJECT('failureRateThreshold', 75, 'slidingWindowSize', 20, 'minimumNumberOfCalls', 10, 'openStateSeconds', 15)
        ),
        1, TRUE);
