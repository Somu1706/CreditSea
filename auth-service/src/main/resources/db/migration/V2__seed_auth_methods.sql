-- Authentication methods available at launch. Only mobile OTP is implemented and enabled.
--
-- Adding email OTP later is one row like this one (identity_type 'EMAIL') plus an
-- EmailOtpAuthMethod bean; nothing else in the schema changes.
INSERT INTO auth_method_config (auth_type, identity_type, enabled, params, description)
VALUES ('MOBILE_OTP', 'MOBILE', TRUE,
        JSON_OBJECT(
            'otpLength', 6,
            'ttlSeconds', 300,                 -- OTP expires after 5 minutes
            'maxAttempts', 3,                  -- wrong guesses allowed per OTP
            'resendCooldownSeconds', 30,       -- minimum gap between two OTPs for one mobile
            'lockoutThreshold', 2,             -- exhausted challenges within the window ...
            'lockoutWindowSeconds', 3600,      -- ... in this window ...
            'lockoutDurationSeconds', 1800     -- ... lock the identity for 30 minutes
        ),
        'Six-digit OTP sent by SMS to a mobile number');
