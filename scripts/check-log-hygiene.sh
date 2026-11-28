#!/usr/bin/env bash
# Scans the logs of every running container for personal data and secrets that must never be
# logged: full PANs, full mobile numbers, OTPs, email addresses and JWTs. Run it after the
# Postman suite (scripts/run-e2e.sh) so the logs contain real traffic.
#
# Exit code 0 = clean, 1 = something leaked (the offending lines are printed, values masked).
set -uo pipefail
cd "$(dirname "$0")/.."

declare -A patterns=(
  [PAN]='\b[A-Z]{3}[ABCFGHLJPT][A-Z][0-9]{4}[A-Z]\b'
  [mobile]='(^|[^0-9a-f-])[6-9][0-9]{9}([^0-9a-f-]|$)'
  [OTP]='(code is |otp"?[:=] ?"?)[0-9]{6}'
  [email]='[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}'
  [JWT]='eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.'
  [bearer]='Bearer [A-Za-z0-9._-]{20,}'
)

leaks=0
for service in $(docker compose ps --services); do
  logs=$(docker compose logs --no-log-prefix "$service" 2>&1)
  lines=$(printf '%s\n' "$logs" | wc -l)
  found=""
  for name in "${!patterns[@]}"; do
    count=$(printf '%s\n' "$logs" | grep -cE "${patterns[$name]}")
    if [ "$count" -gt 0 ]; then
      # MySQL and Redis are third-party images; only our services are held to the rule
      case "$service" in mysql|redis) continue ;; esac
      found="$found $name=$count"
      printf '%s\n' "$logs" | grep -E "${patterns[$name]}" | head -3 | sed -E 's/[0-9]{4,}/####/g' | cut -c1-200 | sed "s/^/    [$service] /"
      leaks=1
    fi
  done
  printf '%-22s %6s lines  %s\n' "$service" "$lines" "${found:-clean}"
done
[ $leaks -eq 0 ] && echo "No PANs, mobile numbers, OTPs, emails or tokens found in the logs."
exit $leaks
