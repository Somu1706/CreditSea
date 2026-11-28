-- bff_db: DDL exported from MySQL 8.4 after applying the Flyway migrations.
-- Source of truth: <service>/src/main/resources/db/migration. Regenerate rather than edit.

CREATE TABLE `downstream_services` (
  `code` varchar(40) NOT NULL,
  `base_url` varchar(255) NOT NULL,
  `audience` varchar(60) NOT NULL,
  `connect_timeout_ms` int NOT NULL DEFAULT '1000',
  `default_timeout_ms` int NOT NULL DEFAULT '3000',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`code`),
  CONSTRAINT `ck_downstream_timeouts` CHECK (((`connect_timeout_ms` between 100 and 10000) and (`default_timeout_ms` between 100 and 60000)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `error_mappings` (
  `id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `service_code` varchar(40) NOT NULL DEFAULT '*',
  `downstream_code` varchar(60) NOT NULL,
  `public_code` varchar(60) NOT NULL,
  `http_status` int NOT NULL,
  `public_message` varchar(255) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_error_mapping` (`service_code`,`downstream_code`),
  CONSTRAINT `ck_error_status` CHECK ((`http_status` between 400 and 599))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `route_config_audit` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `entity_type` varchar(40) NOT NULL,
  `entity_id` varchar(60) DEFAULT NULL,
  `action` varchar(20) NOT NULL,
  `before_state` json DEFAULT NULL,
  `after_state` json DEFAULT NULL,
  `changed_by` varchar(60) NOT NULL,
  `request_id` varchar(64) DEFAULT NULL,
  `changed_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_config_audit_entity` (`entity_type`,`entity_id`,`changed_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `route_rules` (
  `id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `route_id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `rule_type` varchar(40) NOT NULL,
  `phase` varchar(10) NOT NULL DEFAULT 'PRE',
  `execution_order` int NOT NULL,
  `params` json NOT NULL,
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_rule_order` (`route_id`,`phase`,`execution_order`),
  CONSTRAINT `fk_rule_route` FOREIGN KEY (`route_id`) REFERENCES `routes` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_rule_params` CHECK ((json_type(`params`) = _utf8mb4'OBJECT')),
  CONSTRAINT `ck_rule_phase` CHECK ((`phase` in (_utf8mb4'PRE',_utf8mb4'POST')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `route_targets` (
  `id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `route_id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `target_order` int NOT NULL DEFAULT '1',
  `service_code` varchar(40) NOT NULL,
  `http_method` varchar(10) NOT NULL,
  `path_template` varchar(255) NOT NULL,
  `response_key` varchar(60) DEFAULT NULL,
  `required` tinyint(1) NOT NULL DEFAULT '1',
  `timeout_ms` int DEFAULT NULL,
  `retry_attempts` int NOT NULL DEFAULT '0',
  `forward_body` tinyint(1) NOT NULL DEFAULT '1',
  `forward_query` tinyint(1) NOT NULL DEFAULT '1',
  `injected_fields` json DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_target_order` (`route_id`,`target_order`),
  KEY `fk_target_service` (`service_code`),
  CONSTRAINT `fk_target_route` FOREIGN KEY (`route_id`) REFERENCES `routes` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_target_service` FOREIGN KEY (`service_code`) REFERENCES `downstream_services` (`code`),
  CONSTRAINT `ck_target_injected` CHECK (((`injected_fields` is null) or (json_type(`injected_fields`) = _utf8mb4'OBJECT'))),
  CONSTRAINT `ck_target_method` CHECK ((`http_method` in (_utf8mb4'GET',_utf8mb4'POST',_utf8mb4'PUT',_utf8mb4'PATCH',_utf8mb4'DELETE'))),
  CONSTRAINT `ck_target_path` CHECK ((`path_template` like _utf8mb4'/%')),
  CONSTRAINT `ck_target_retry` CHECK (((`retry_attempts` between 0 and 3) and ((`retry_attempts` = 0) or (`http_method` = _utf8mb4'GET'))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `routes` (
  `id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
  `route_key` varchar(80) NOT NULL,
  `http_method` varchar(10) NOT NULL,
  `path_pattern` varchar(200) NOT NULL,
  `mode` varchar(20) NOT NULL DEFAULT 'PROXY',
  `timeout_ms` int NOT NULL DEFAULT '3000',
  `priority` int NOT NULL DEFAULT '100',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `description` varchar(255) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `version` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_route_key` (`route_key`),
  UNIQUE KEY `uk_route_endpoint` (`http_method`,`path_pattern`),
  CONSTRAINT `ck_route_method` CHECK ((`http_method` in (_utf8mb4'GET',_utf8mb4'POST',_utf8mb4'PUT',_utf8mb4'PATCH',_utf8mb4'DELETE'))),
  CONSTRAINT `ck_route_mode` CHECK ((`mode` in (_utf8mb4'PROXY',_utf8mb4'AGGREGATE'))),
  CONSTRAINT `ck_route_path` CHECK ((`path_pattern` like _utf8mb4'/%')),
  CONSTRAINT `ck_route_timeout` CHECK ((`timeout_ms` between 100 and 60000))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
