#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."

fail() {
    printf 'Readiness check failed: %s\n' "$1" >&2
    exit 1
}

port="${LOCAL_HTTP_PORT:-8080}"
[[ "$port" =~ ^[0-9]{1,5}$ ]] && (( 10#$port > 0 && 10#$port <= 65535 )) ||
    fail 'LOCAL_HTTP_PORT must be a valid TCP port'

latest=0
for migration in src/main/resources/db/migration/V*__*.sql; do
    name="${migration##*/}"
    [[ "$name" =~ ^V([0-9]+)__ ]] || continue
    version=$((10#${BASH_REMATCH[1]}))
    if (( version > latest )); then
        latest=$version
    fi
done
(( latest > 0 )) || fail 'no versioned Flyway migrations found'

docker compose exec -T postgres sh -ec '
    PGPASSWORD="$POSTGRES_PASSWORD" psql -X --no-password -Atq \
        -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "select 1"
' >/dev/null || fail 'PostgreSQL probe'
printf 'OK PostgreSQL\n'

actual=$(docker compose exec -T postgres sh -ec '
    PGPASSWORD="$POSTGRES_PASSWORD" psql -X --no-password -Atq \
        -U "$POSTGRES_USER" -d "$POSTGRES_DB"
' <<'SQL'
select version
from flyway_schema_history
where success and version is not null
  and not exists (select 1 from flyway_schema_history where not success)
order by installed_rank desc
limit 1;
SQL
) || fail 'Flyway history probe'
[[ "$actual" == "$latest" ]] || fail "expected successful Flyway V$latest in the local Compose DB"
printf 'OK Flyway V%s\n' "$latest"

docker compose exec -T kafka /opt/kafka/bin/kafka-topics.sh \
    --bootstrap-server localhost:9092 --list >/dev/null || fail 'Kafka probe'
printf 'OK Kafka\n'

curl --fail --silent --show-error --max-time 5 "http://127.0.0.1:$port/actuator/health" |
    python3 -c 'import json, sys; sys.exit(0 if json.load(sys.stdin).get("status") == "UP" else 1)' ||
    fail 'application health probe'
printf 'OK application health\n'
