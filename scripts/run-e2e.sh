#!/usr/bin/env bash
# Runs the Postman collections with Newman, from a container on the stack's internal network,
# so nothing has to be installed on the host. Start the stack first (./start.sh).
#
#   scripts/run-e2e.sh                 all five collections, in order
#   scripts/run-e2e.sh 5               only the end-to-end journey
#   scripts/run-e2e.sh 1 2             BFF public APIs, then Auth internal APIs
#
# Exit code is non-zero if any assertion fails. JUnit reports go to postman/results/.
set -euo pipefail
cd "$(dirname "$0")/.."

[ -f .env ] || { echo "No .env file: run ./start.sh first." >&2; exit 1; }
secret=$(grep -E '^SVC_SECRET_EVALUATOR=' .env | cut -d= -f2-)

container=$(docker compose ps -q bff-service)
[ -n "$container" ] || { echo "The stack is not running: run ./start.sh first." >&2; exit 1; }
network=$(docker inspect -f '{{range $name, $_ := .NetworkSettings.Networks}}{{println $name}}{{end}}' "$container" | grep -m1 backend)

selected=("$@")
[ ${#selected[@]} -gt 0 ] || selected=(1 2 3 4 5)

mkdir -p postman/results
status=0
for n in "${selected[@]}"; do
  file=$(cd postman && ls ${n}-*.postman_collection.json)
  echo
  echo "=============================================================== ${file}"
  docker run --rm --network "$network" \
    -v "$PWD/postman:/etc/newman" \
    postman/newman:6-alpine run "$file" \
      --environment CreditSea-docker.postman_environment.json \
      --env-var "evaluatorSecret=${secret}" \
      --reporters cli,junit --reporter-junit-export "results/${file%.postman_collection.json}.xml" \
      --color on || status=1
done
exit $status
