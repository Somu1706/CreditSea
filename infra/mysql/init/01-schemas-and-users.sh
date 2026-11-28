#!/bin/bash
# Runs once, on the first start of an empty MySQL volume (docker-entrypoint-initdb.d).
#
# Database-per-service, enforced by MySQL itself: each service gets its own schema and a user
# that is granted privileges on that schema only. A query from one service into another
# service's tables fails with "access denied", rather than relying on discipline.
#
# Service users hold DDL rights on their own schema because each service runs its own Flyway
# migrations at startup. In production, migrations would run under a separate migration user
# and the runtime user would keep DML rights only.
set -euo pipefail

mysql --protocol=socket -uroot -p"${MYSQL_ROOT_PASSWORD}" <<SQL
CREATE DATABASE IF NOT EXISTS bff_db      CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS auth_db     CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS customer_db CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS kyc_db      CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

CREATE USER IF NOT EXISTS '${BFF_DB_USER}'@'%'      IDENTIFIED BY '${BFF_DB_PASSWORD}';
CREATE USER IF NOT EXISTS '${AUTH_DB_USER}'@'%'     IDENTIFIED BY '${AUTH_DB_PASSWORD}';
CREATE USER IF NOT EXISTS '${CUSTOMER_DB_USER}'@'%' IDENTIFIED BY '${CUSTOMER_DB_PASSWORD}';
CREATE USER IF NOT EXISTS '${KYC_DB_USER}'@'%'      IDENTIFIED BY '${KYC_DB_PASSWORD}';

GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, DROP, INDEX, REFERENCES, CREATE VIEW, TRIGGER
    ON bff_db.*      TO '${BFF_DB_USER}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, DROP, INDEX, REFERENCES, CREATE VIEW, TRIGGER
    ON auth_db.*     TO '${AUTH_DB_USER}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, DROP, INDEX, REFERENCES, CREATE VIEW, TRIGGER
    ON customer_db.* TO '${CUSTOMER_DB_USER}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, DROP, INDEX, REFERENCES, CREATE VIEW, TRIGGER
    ON kyc_db.*      TO '${KYC_DB_USER}'@'%';

-- Read-only account for evaluators to inspect every schema after each step of the journey.
CREATE USER IF NOT EXISTS '${EVALUATOR_DB_USER}'@'%' IDENTIFIED BY '${EVALUATOR_DB_PASSWORD}';
GRANT SELECT ON bff_db.*      TO '${EVALUATOR_DB_USER}'@'%';
GRANT SELECT ON auth_db.*     TO '${EVALUATOR_DB_USER}'@'%';
GRANT SELECT ON customer_db.* TO '${EVALUATOR_DB_USER}'@'%';
GRANT SELECT ON kyc_db.*      TO '${EVALUATOR_DB_USER}'@'%';

FLUSH PRIVILEGES;
SQL

echo "Created schemas bff_db, auth_db, customer_db, kyc_db and their service users."
