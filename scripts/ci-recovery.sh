#!/usr/bin/env bash
set -euo pipefail
# This script operates only on this repository's disposable GitHub-hosted CI project.
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]]
[[ -n "${COMPOSE_PROJECT_NAME:-}" && "$COMPOSE_PROJECT_NAME" == companion_ci_* ]]
db() { docker compose exec -T postgres psql -X -v ON_ERROR_STOP=1 -U companion -d "$1" -tAc "$2"; }
wait_ready() {
  curl -fsS --retry 30 --retry-all-errors --retry-delay 1 --max-time 3 http://127.0.0.1:8080/actuator/health/readiness >/dev/null
}
check_down() {
  local response
  response=$(curl --silent --max-time 12 -o /dev/null -w '%{http_code}' http://127.0.0.1:8080/actuator/health/readiness)
  [[ "$response" == 503 ]]
}
count=$(db emotion_companion 'SELECT count(*) FROM chat_message')
[[ "$count" -gt 0 ]]
docker compose exec -T postgres pg_dump -U companion -Fc emotion_companion > "$RUNNER_TEMP/companion-ci.dump"
docker compose exec -T postgres createdb -U companion companion_restore
docker compose exec -T postgres pg_restore -U companion --exit-on-error -d companion_restore < "$RUNNER_TEMP/companion-ci.dump"
[[ "$(db companion_restore 'SELECT count(*) FROM chat_message')" == "$count" ]]
[[ "$(db companion_restore 'SELECT count(*) FROM knowledge.card')" == 20 ]]
docker compose stop redis
check_down
docker compose up -d --wait redis
wait_ready
docker compose stop postgres
check_down
docker compose up -d --wait postgres
wait_ready
[[ "$(db emotion_companion 'SELECT count(*) FROM chat_message')" == "$count" ]]
echo 'Verified backup restore into a new DB, dependency readiness transitions and durable message count.'
