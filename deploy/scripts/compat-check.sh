#!/usr/bin/env bash
# Expand/contract guard (docs/deployment.md): applies the NEW release's migrations to a throwaway
# Postgres, then starts the CURRENT release's API against that schema (Hibernate validates it) and
# requires it to become ready and serve /api/v1/health within 90 s. Catches dropped or renamed
# tables and columns the running release still uses; not semantic changes (see the docs).
# Runs wherever Docker runs (the deployment workflow, a laptop); needs both images pullable.
#
# Usage: compat-check.sh <new-api-image> <current-api-image>
# Exit codes: 0 compatible; 1 the current release does not start on the new schema;
# 2 the new release's migrations fail on their own; 3 usage or infrastructure error.
set -euo pipefail

POSTGRES_IMAGE=${COMPAT_POSTGRES_IMAGE:-postgres:18-alpine}
VALKEY_IMAGE=${COMPAT_VALKEY_IMAGE:-valkey/valkey:9.2-alpine}
BOOT_TIMEOUT=${COMPAT_BOOT_TIMEOUT:-90}

[ $# -eq 2 ] || { echo "usage: $0 <new-api-image> <current-api-image>" >&2; exit 3; }
new_image=$1
current_image=$2

run_id=compat-$$-$RANDOM
network=$run_id
log() { printf 'compat-check: %s\n' "$*" >&2; }
cleanup() {
  docker rm -f "$run_id-postgres" "$run_id-valkey" "$run_id-api" >/dev/null 2>&1 || true
  docker network rm "$network" >/dev/null 2>&1 || true
}
trap cleanup EXIT

# Settings the cloud profile requires; storage is never contacted during these checks. Everything
# here lives only in the throwaway containers.
app_env=(
  -e DB_HOST=postgres -e DB_NAME=insta -e DB_USER=insta -e DB_PASSWORD=compat
  -e REDIS_HOST=valkey
  -e R2_ACCESS_KEY_ID=compat -e R2_SECRET_ACCESS_KEY=compat
  -e APP_STORAGE_ENDPOINT=http://storage.invalid -e APP_STORAGE_BUCKET=media -e APP_STORAGE_UPLOADS_BUCKET=uploads
  -e MEDIA_PUBLIC_BASE_URL=https://img.invalid -e APP_WEB_ALLOWED_ORIGINS=https://web.invalid
  -e AUTH_JWT_SECRET=compat-check-throwaway-signing-key-0123456789
  -e ENVIRONMENT=compat -e APP_TELEMETRY_EXPORT_ENABLED=false
)

for image in "$new_image" "$current_image"; do
  docker image inspect "$image" >/dev/null 2>&1 || docker pull --quiet "$image" >/dev/null ||
    { log "cannot pull $image"; exit 3; }
done

docker network create "$network" >/dev/null
docker run -d --name "$run_id-postgres" --network "$network" --network-alias postgres \
  -e POSTGRES_DB=insta -e POSTGRES_USER=insta -e POSTGRES_PASSWORD=compat "$POSTGRES_IMAGE" >/dev/null
docker run -d --name "$run_id-valkey" --network "$network" --network-alias valkey "$VALKEY_IMAGE" >/dev/null

for _ in $(seq 60); do
  # Ready on the network, not just the init-time socket.
  docker exec "$run_id-postgres" pg_isready -h 127.0.0.1 -U insta -d insta >/dev/null 2>&1 && break
  sleep 1
done
docker exec "$run_id-postgres" pg_isready -h 127.0.0.1 -U insta -d insta >/dev/null || { log "Postgres did not start"; exit 3; }

log "applying the migrations of $new_image"
if ! docker run --rm --network "$network" "${app_env[@]}" -e SPRING_PROFILES_ACTIVE=cloud,migrate "$new_image"; then
  log "the new release's migrations fail on an empty database"
  exit 2
fi

log "starting $current_image on the new schema"
docker run -d --name "$run_id-api" --network "$network" "${app_env[@]}" \
  -e SPRING_PROFILES_ACTIVE=cloud -e SPRING_JPA_HIBERNATE_DDL_AUTO=validate "$current_image" >/dev/null

probe() { docker exec "$run_id-api" wget -qO- "$1" >/dev/null 2>&1; }
deadline=$((SECONDS + BOOT_TIMEOUT))
while [ "$SECONDS" -lt "$deadline" ]; do
  if [ "$(docker inspect -f '{{.State.Running}}' "$run_id-api")" != true ]; then
    break
  fi
  if probe http://localhost:8081/actuator/health/readiness && probe http://localhost:8080/api/v1/health; then
    log "compatible: the current release is ready on the new schema"
    exit 0
  fi
  sleep 2
done

log "INCOMPATIBLE: the current release exited or was not ready on the new schema within ${BOOT_TIMEOUT}s"
docker logs --tail 80 "$run_id-api" >&2 || true
exit 1
