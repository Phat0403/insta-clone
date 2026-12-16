#!/usr/bin/env bash
# Rolls out a release on an environment VM (run as root; docs/deployment.md). The release bundle
# (compose.prod*.yaml, Caddyfile, scripts/) must already be at /opt/insta/<sha>/.
#
#   deploy.sh <sha>        render config, start Caddy/Valkey[/Postgres], migrate, roll out worker then
#                          api; if they do not become healthy, restore the previous release
#   deploy.sh --rollback   start the previous release again (no migrations) and swap the records
#
# Release records: /opt/insta/release/{current,previous} (full SHAs) and history (one line per run).
# Exit codes: 0 done; 10 migration failed (nothing rolled out, previous release untouched);
# 20 rollout failed, previous release restored; 21 rollout failed and nothing could be restored;
# 30 no previous release to roll back to; 1 any other error.
set -euo pipefail

INSTA_HOME=${INSTA_HOME:-/opt/insta}
RELEASES=$INSTA_HOME/release
KEEP_BUNDLES=5
WAIT_TIMEOUT=300

log() { printf '%s deploy: %s\n' "$(date -u +%FT%TZ)" "$*" >&2; }
compose() { (cd "$INSTA_HOME" && docker compose "$@"); }
record() { cat "$RELEASES/$1" 2>/dev/null || true; }
append_history() { printf '%s %s %s\n' "$(date -u +%FT%TZ)" "$1" "$2" >> "$RELEASES/history"; }
is_sha() { [[ $1 =~ ^[0-9a-f]{40}$ ]]; }

# Points /opt/insta/.env at release <sha> (its bundle, its image tag) and logs in to the registry.
# Explicit `|| return`: functions called in an `if` condition run without errexit.
activate() {
  local sha=$1 registry
  [ -f "$INSTA_HOME/$sha/compose.prod.yaml" ] || { log "bundle $INSTA_HOME/$sha missing"; return 1; }
  bash "$INSTA_HOME/$sha/scripts/render-env.sh" "$INSTA_HOME/$sha" "$sha" || return 1
  registry=$(sed -n 's/^REGISTRY_URL=//p' "$INSTA_HOME/.env") || return 1
  gcloud auth print-access-token | docker login -u oauth2accesstoken --password-stdin "https://${registry%%/*}" >/dev/null
}

# Whether profile $1 is active in /opt/insta/.env (COMPOSE_PROFILES is comma-separated).
has_profile() {
  [[ ,$(sed -n 's/^COMPOSE_PROFILES=//p' "$INSTA_HOME/.env"), == *,"$1",* ]]
}

# Pulls the release's images and starts Caddy, Valkey, (economy mode) Postgres and (profile otel)
# the telemetry collector. A collector that does not start is logged, never a failed release.
start_infra() {
  local services=(caddy valkey)
  if has_profile local-db; then
    services+=(postgres)
  fi
  compose pull --quiet && compose up -d --wait --wait-timeout "$WAIT_TIMEOUT" "${services[@]}" || return 1
  if has_profile otel; then
    compose up -d otel-collector || log "telemetry collector did not start; continuing without telemetry"
  fi
}

# Worker first: it must handle the job types the new api starts creating.
start_app() {
  compose up -d --wait --wait-timeout "$WAIT_TIMEOUT" worker &&
    compose up -d --wait --wait-timeout "$WAIT_TIMEOUT" api
}

# Keeps the newest bundles plus the current and previous ones; removes app images of other releases.
prune() {
  local current previous registry dir sha image kept=0
  current=$(record current)
  previous=$(record previous)
  # shellcheck disable=SC2012 # directory names are SHAs (or certs/, release/), newest first
  for dir in $(ls -1dt "$INSTA_HOME"/*/); do
    sha=$(basename "$dir")
    is_sha "$sha" || continue
    kept=$((kept + 1))
    if [ "$kept" -gt "$KEEP_BUNDLES" ] && [ "$sha" != "$current" ] && [ "$sha" != "$previous" ]; then
      rm -rf "$dir"
    fi
  done
  registry=$(sed -n 's/^REGISTRY_URL=//p' "$INSTA_HOME/.env")
  for image in $(docker image ls --format '{{.Repository}}:{{.Tag}}' | grep -E "^$registry/(api|worker):"); do
    case ${image##*:} in
      "$current" | "$previous") ;;
      *) docker image rm "$image" >/dev/null || true ;;
    esac
  done
  docker image prune -f >/dev/null
}

deploy() {
  local sha=$1 current
  current=$(record current)
  log "deploying $sha (current: ${current:-none})"

  if ! { activate "$sha" && start_infra; }; then
    log "preparing release $sha failed; nothing rolled out"
    append_history "$sha" prepare-failed
    if [ -n "$current" ]; then activate "$current" || true; fi
    exit 1
  fi

  log "migrating"
  if ! compose run --rm --no-deps migrate; then
    log "migration failed; release $sha not rolled out"
    append_history "$sha" migration-failed
    if [ -n "$current" ]; then activate "$current" || true; fi
    exit 10
  fi

  log "starting worker and api"
  if ! start_app; then
    compose logs --no-color --tail 100 worker api >&2 || true
    append_history "$sha" rollout-failed
    if [ -z "$current" ] || [ "$current" = "$sha" ]; then
      log "rollout failed and there is no previous release to restore"
      exit 21
    fi
    log "rollout failed; restoring $current"
    if activate "$current" && start_app; then
      append_history "$current" restored
      exit 20
    fi
    log "restoring $current failed"
    exit 21
  fi

  if [ "$current" != "$sha" ]; then
    [ -z "$current" ] || printf '%s\n' "$current" > "$RELEASES/previous"
    printf '%s\n' "$sha" > "$RELEASES/current"
  fi
  append_history "$sha" deployed
  prune
  log "release $sha is running"
}

rollback() {
  local current previous
  current=$(record current)
  previous=$(record previous)
  if [ -z "$previous" ]; then
    log "no previous release recorded"
    exit 30
  fi
  log "rolling back from ${current:-none} to $previous"
  if ! { activate "$previous" && start_infra && start_app; }; then
    compose logs --no-color --tail 100 worker api >&2 || true
    append_history "$previous" rollback-failed
    exit 21
  fi
  printf '%s\n' "$previous" > "$RELEASES/current"
  [ -z "$current" ] || printf '%s\n' "$current" > "$RELEASES/previous"
  append_history "$previous" rolled-back
  log "release $previous is running"
}

[ "$(id -u)" -eq 0 ] || { echo "run as root (sudo)" >&2; exit 1; }
[ $# -eq 1 ] || { echo "usage: $0 <sha> | --rollback" >&2; exit 1; }

install -d -m 755 "$RELEASES"
# One deployment at a time on this VM (a manual run and the workflow cannot overlap).
exec 9> "$INSTA_HOME/.deploy.lock"
flock -w 900 9 || { log "another deployment holds the lock"; exit 1; }

case $1 in
  --rollback) rollback ;;
  *)
    is_sha "$1" || { echo "not a full commit SHA: $1" >&2; exit 1; }
    deploy "$1"
    ;;
esac
