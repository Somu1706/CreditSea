#!/usr/bin/env bash
# Builds and starts the whole platform with one command. Needs only Docker (with Compose v2).
#
# What happens:
#   1. .env is created from .env.example on first run (dev-only secrets)
#   2. images are built (Maven runs inside Docker; the first build downloads dependencies)
#   3. MySQL creates the four schemas and their users; each service applies its own Flyway
#      migrations and seed data as it starts
#   4. the script waits until every container reports healthy, then prints the URLs
set -euo pipefail
cd "$(dirname "$0")"

if ! command -v docker >/dev/null 2>&1; then
  echo "Docker is required but was not found. Install Docker Desktop or Docker Engine first." >&2
  exit 1
fi
if ! docker compose version >/dev/null 2>&1; then
  echo "Docker Compose v2 ('docker compose') is required." >&2
  exit 1
fi
if ! docker info >/dev/null 2>&1; then
  echo "The Docker daemon is not running. Start Docker and try again." >&2
  exit 1
fi

if [ ! -f .env ]; then
  cp .env.example .env
  echo "Created .env from .env.example (development-only secrets)."
fi

# shellcheck disable=SC1091
set -a; . ./.env; set +a

echo "Building images and starting containers. The first build downloads Maven dependencies and can take several minutes..."
if ! docker compose up -d --build --wait --wait-timeout 600; then
  echo >&2
  echo "Some services did not become healthy. Current state:" >&2
  docker compose ps >&2
  echo >&2
  echo "Inspect a service with: docker compose logs <service>" >&2
  exit 1
fi

cat <<EOF

All services are up and healthy.

  Public API (BFF)        http://localhost:${BFF_HOST_PORT:-8080}
  Swagger UI (BFF)        http://localhost:${BFF_HOST_PORT:-8080}/swagger-ui.html

  Internal services (localhost only, for evaluation)
    Auth Service          http://localhost:${AUTH_HOST_PORT:-8081}
    Customer Service      http://localhost:${CUSTOMER_HOST_PORT:-8082}
    KYC Service           http://localhost:${KYC_HOST_PORT:-8083}
    Mock SMS Provider     http://localhost:${MOCK_SMS_HOST_PORT:-8091}
    Mock CERSAI Registry  http://localhost:${MOCK_CERSAI_HOST_PORT:-8092}

  MySQL   localhost:${MYSQL_HOST_PORT:-3307}   schemas: bff_db, auth_db, customer_db, kyc_db
          read-only user: ${EVALUATOR_DB_USER} (password in .env)
          docker compose exec mysql mysql -u${EVALUATOR_DB_USER} -p
  Redis   localhost:${REDIS_HOST_PORT:-6380}
          docker compose exec redis redis-cli --user admin --pass "\$REDIS_ADMIN_PASSWORD"

  Postman   import postman/*.json (environment: "CreditSea — local")
  Newman    scripts/run-e2e.sh        runs all five collections inside Docker

Stop everything and delete data with ./stop.sh
EOF
