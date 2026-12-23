#!/usr/bin/env bash
# Builds and starts the stack with Docker Compose, checks its health and removes it.
# Uses its own project name, ports and volume, so local data is not touched.
set -euo pipefail

cd "$(dirname "$0")/.."
export COMPOSE_PROJECT_NAME="starter-smoke-$$"
export BACKEND_BIND=127.0.0.1 DB_PORT="${SMOKE_DB_PORT:-55432}" BACKEND_PORT="${SMOKE_BACKEND_PORT:-58080}"
# Fails the start if the JVM cannot use the AOT cache built into the image, instead of ignoring it.
export JAVA_TOOL_OPTIONS="-XX:AOTMode=on"
DB_PASSWORD="$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')"
export DB_PASSWORD
# The login stays off, whatever the local .env says.
export AUTH_GOOGLE_CLIENT_ID= AUTH_GOOGLE_CLIENT_SECRET= AUTH_ALLOWED_EMAILS=

trap 'docker compose down --volumes --rmi local >/dev/null 2>&1' EXIT
docker compose up --build --detach

deadline=$((SECONDS + 120))
until response="$(curl -sf --max-time 5 "http://127.0.0.1:$BACKEND_PORT/actuator/health")"; do
  if [[ -z "$(docker compose ps --status running --quiet backend)" ]] || ((SECONDS >= deadline)); then
    echo "The backend did not become healthy" >&2
    docker compose logs backend >&2
    exit 1
  fi
  sleep 1
done

[[ "$response" == *'"status":"UP"'* ]] || { echo "Unexpected health response: $response" >&2; exit 1; }
echo "Healthy: $response"
