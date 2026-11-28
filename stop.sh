#!/usr/bin/env bash
# Stops every container and removes the MySQL and Redis volumes, so the next ./start.sh begins
# from a clean database (migrations and seed data run again).
set -euo pipefail
cd "$(dirname "$0")"

if [ ! -f .env ]; then
  # Compose needs the variables to parse the file, even when only tearing down.
  cp .env.example .env
fi

docker compose down --volumes --remove-orphans
echo "All containers stopped; volumes removed."
