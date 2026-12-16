#!/usr/bin/env bash
# Creates or updates the dashboards in deploy/grafana/dashboards/ in a Grafana stack (Grafana
# Cloud or local), in folder "insta" (docs/observability.md#dashboards). Idempotent: each dashboard
# keeps its uid, an upload replaces the previous version (Grafana keeps the version history).
#
#   GRAFANA_URL=https://<stack>.grafana.net GRAFANA_SA_TOKEN=glsa_... bash deploy/scripts/grafana-dashboards.sh
#
# GRAFANA_SA_TOKEN: a service account token with the Editor role. Needs curl and jq.
set -euo pipefail

: "${GRAFANA_URL:?set GRAFANA_URL, e.g. https://<stack>.grafana.net}"
: "${GRAFANA_SA_TOKEN:?set GRAFANA_SA_TOKEN (service account token, Editor role)}"
FOLDER_UID=insta
FOLDER_TITLE=insta
dir=$(cd "$(dirname "$0")/../grafana/dashboards" && pwd)
url=${GRAFANA_URL%/}

api() {
  local method=$1 path=$2
  shift 2
  curl -sS --fail-with-body -X "$method" -H "Authorization: Bearer $GRAFANA_SA_TOKEN" \
    -H 'Content-Type: application/json' "$url$path" "$@"
}

if ! api GET "/api/folders/$FOLDER_UID" >/dev/null 2>&1; then
  api POST /api/folders -d "$(jq -n --arg uid "$FOLDER_UID" --arg title "$FOLDER_TITLE" '{uid: $uid, title: $title}')" >/dev/null
  echo "created folder $FOLDER_TITLE"
fi

for file in "$dir"/*.json; do
  # id null: matched by uid, so the same file updates the same dashboard in any stack.
  jq --arg folder "$FOLDER_UID" '{dashboard: (. + {id: null}), folderUid: $folder, overwrite: true,
      message: "deploy/scripts/grafana-dashboards.sh"}' "$file" |
    api POST /api/dashboards/db -d @- |
    jq -r --arg file "$(basename "$file")" '"\($file): \(.status) \(.url)"'
done
