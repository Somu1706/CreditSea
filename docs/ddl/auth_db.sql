-- auth_db: DDL exported from MySQL 8.4 after applying the Flyway migrations.
-- Source of truth: <service>/src/main/resources/db/migration. Regenerate rather than edit.

CREATE TABLE `auth_audit_events` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `event_type` varchar(40) NOT NULL,
  `auth_type` varchar(40) DEFAULT NULL,
  `user_id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci DEFAULT NULL,
  `identity_hash` char(64) CHARACTER SET ascii COLLATE ascii_general_ci DEFAULT NULL,
  `session_id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci DEFAULT NULL,
  `challenge_id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci DEFAULT NULL,
  `reason_code` varchar(60) DEFAULT NULL,
  `client_ip` varchar(45) DEFAULT NULL,
  `request_id` varchar(64) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_audit_identity` (`identity_hash`,`created_at`),
  KEY `idx_audit_user` (`user_id`,`created_at`),
  KEY `idx_audit_type` (`event_type`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `auth_challenges` (
  `id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `auth_type` varchar(40) NOT NULL,
  `identity_type` varchar(40) NOT NULL,
  `identity_hash` char(64) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `user_id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci DEFAULT NULL,
  `secret_hash` char(64) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `status` varchar(20) NOT NULL DEFAULT 'PENDING',
  `attempt_count` int NOT NULL DEFAULT '0',
  `max_attempts` int NOT NULL,
  `expires_at` datetime(3) NOT NULL,
  `verified_at` datetime(3) DEFAULT NULL,
  `delivery_reference` varchar(100) DEFAULT NULL,
  `client_ip` varchar(45) DEFAULT NULL,
  `device_id` varchar(100) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `version` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  KEY `idx_challenge_identity` (`identity_hash`,`auth_type`,`status`,`created_at`),
  KEY `idx_challenge_expiry` (`status`,`expires_at`),
  CONSTRAINT `ck_challenge_attempts` CHECK (((`attempt_count` >= 0) and (`attempt_count` <= `max_attempts`))),
  CONSTRAINT `ck_challenge_status` CHECK ((`status` in (_utf8mb4'PENDING',_utf8mb4'VERIFIED',_utf8mb4'EXPIRED',_utf8mb4'EXHAUSTED',_utf8mb4'SUPERSEDED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `auth_credentials` (
  `id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `user_id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `identity_id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci DEFAULT NULL,
  `auth_type` varchar(40) NOT NULL,
  `credential_key` varchar(100) NOT NULL DEFAULT 'default',
  `secret_hash` varchar(255) DEFAULT NULL,
  `attributes` json DEFAULT NULL,
  `status` varchar(20) NOT NULL DEFAULT 'ACTIVE',
  `failed_attempts` int NOT NULL DEFAULT '0',
  `last_used_at` datetime(3) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `version` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_credential` (`user_id`,`auth_type`,`credential_key`),
  KEY `fk_credential_identity` (`identity_id`),
  CONSTRAINT `fk_credential_identity` FOREIGN KEY (`identity_id`) REFERENCES `auth_identities` (`id`),
  CONSTRAINT `fk_credential_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`),
  CONSTRAINT `ck_credential_status` CHECK ((`status` in (_utf8mb4'ACTIVE',_utf8mb4'REVOKED',_utf8mb4'LOCKED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `auth_identities` (
  `id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `user_id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `identity_type` varchar(40) NOT NULL,
  `value_hash` char(64) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `value_enc` varchar(512) NOT NULL,
  `value_masked` varchar(64) NOT NULL,
  `status` varchar(20) NOT NULL DEFAULT 'ACTIVE',
  `verified_at` datetime(3) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `version` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_identity_value` (`identity_type`,`value_hash`),
  KEY `idx_identity_user` (`user_id`),
  CONSTRAINT `fk_identity_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`),
  CONSTRAINT `ck_identity_status` CHECK ((`status` in (_utf8mb4'ACTIVE',_utf8mb4'REVOKED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `auth_method_config` (
  `auth_type` varchar(40) NOT NULL,
  `identity_type` varchar(40) NOT NULL,
  `enabled` tinyint(1) NOT NULL DEFAULT '0',
  `params` json NOT NULL,
  `description` varchar(255) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`auth_type`),
  CONSTRAINT `ck_auth_method_params` CHECK ((json_type(`params`) = _utf8mb4'OBJECT'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `identity_lockouts` (
  `identity_hash` char(64) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `auth_type` varchar(40) NOT NULL,
  `failure_count` int NOT NULL DEFAULT '0',
  `window_started_at` datetime(3) NOT NULL,
  `locked_until` datetime(3) DEFAULT NULL,
  `last_failure_at` datetime(3) DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `version` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`identity_hash`,`auth_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `refresh_tokens` (
  `id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `session_id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `token_hash` char(64) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `issued_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `expires_at` datetime(3) NOT NULL,
  `rotated_at` datetime(3) DEFAULT NULL,
  `replaced_by_id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci DEFAULT NULL,
  `revoked_at` datetime(3) DEFAULT NULL,
  `revoke_reason` varchar(40) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_refresh_token_hash` (`token_hash`),
  KEY `idx_refresh_session` (`session_id`),
  CONSTRAINT `fk_refresh_session` FOREIGN KEY (`session_id`) REFERENCES `sessions` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `sessions` (
  `id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `user_id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `identity_id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `auth_type` varchar(40) NOT NULL,
  `device_id` varchar(100) DEFAULT NULL,
  `client_ip` varchar(45) DEFAULT NULL,
  `user_agent` varchar(255) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `last_seen_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `expires_at` datetime(3) NOT NULL,
  `revoked_at` datetime(3) DEFAULT NULL,
  `revoke_reason` varchar(40) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  KEY `fk_session_identity` (`identity_id`),
  KEY `idx_session_user_active` (`user_id`,`revoked_at`),
  CONSTRAINT `fk_session_identity` FOREIGN KEY (`identity_id`) REFERENCES `auth_identities` (`id`),
  CONSTRAINT `fk_session_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `users` (
  `id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `status` varchar(20) NOT NULL DEFAULT 'ACTIVE',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `version` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  CONSTRAINT `ck_users_status` CHECK ((`status` in (_utf8mb4'ACTIVE',_utf8mb4'LOCKED',_utf8mb4'DISABLED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
