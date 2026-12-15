#!/usr/bin/env bash
# Destroys one environment (infra/terraform/envs/<env>) and verifies that nothing billable of it
# remains. Bootstrap (state bucket, WIF, registry, budgets) is not touched.
#
# Usage:   infra/scripts/teardown.sh <env>          (Windows: run in Git Bash or WSL)
# Needs:   terraform (or $TERRAFORM), gcloud, curl, jq; CLOUDFLARE_API_TOKEN and GCP credentials
#          (GOOGLE_OAUTH_ACCESS_TOKEN or ADC) as for `terraform apply`; the root must already be
#          initialised against the state bucket (terraform init -backend-config=...).
# Optional: aws CLI, used only if the destroy has to be retried after emptying the R2 buckets.
#
# R2 buckets are created with force_destroy, so the destroy empties them itself. If the destroy
# still fails, the script deletes the Pages project's deployments (a project with many deployments
# cannot be deleted) and empties the buckets with the aws CLI, then retries once.
set -euo pipefail

usage() { echo "usage: $0 <env>" >&2; exit 2; }
[ $# -eq 1 ] || usage
env_name="$1"

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
root="$repo_root/infra/terraform/envs/$env_name"
[ -d "$root" ] || { echo "No environment root at infra/terraform/envs/$env_name" >&2; exit 2; }

tf="${TERRAFORM:-terraform}"
for cmd in "$tf" gcloud curl jq; do
  command -v "$cmd" >/dev/null 2>&1 || { echo "Missing required command: $cmd" >&2; exit 2; }
done
[ -n "${CLOUDFLARE_API_TOKEN:-}" ] || { echo "CLOUDFLARE_API_TOKEN is not set" >&2; exit 2; }

read -r -p "This DELETES every resource of environment '$env_name', including its data. Type the environment name to confirm: " answer
if [ "$answer" != "$env_name" ]; then
  echo "Confirmation did not match; nothing was deleted."
  exit 1
fi

# Identifiers needed after the state is gone.
out="$("$tf" -chdir="$root" output -json environment)"
field() { jq -r --arg k "$1" '.[$k]' <<<"$out"; }
project="$(field project_id)"
account="$(field cloudflare_account_id)"
pages_project="$(field pages_project)"
buckets=("$(field media_bucket)" "$(field uploads_bucket)")
r2_endpoint="$(field r2_endpoint)"

cf_api="https://api.cloudflare.com/client/v4/accounts/$account"
cf() { curl -sS -H "Authorization: Bearer $CLOUDFLARE_API_TOKEN" "$@"; }

delete_pages_deployments() {
  echo "Deleting deployments of Pages project $pages_project ..."
  while :; do
    ids="$(cf "$cf_api/pages/projects/$pages_project/deployments?per_page=25" | jq -r '.result[]?.id')"
    [ -n "$ids" ] || break
    for id in $ids; do
      cf -X DELETE -o /dev/null "$cf_api/pages/projects/$pages_project/deployments/$id?force=true"
    done
  done
}

empty_buckets() {
  if ! command -v aws >/dev/null 2>&1; then
    echo "aws CLI not found; skipping manual bucket emptying." >&2
    return 0
  fi
  local key_id secret
  key_id="$(gcloud secrets versions access latest --project "$project" --secret "$env_name-r2-access-key-id" 2>/dev/null)" || key_id=""
  secret="$(gcloud secrets versions access latest --project "$project" --secret "$env_name-r2-secret-access-key" 2>/dev/null)" || secret=""
  if [ -z "$key_id" ] || [ -z "$secret" ]; then
    echo "R2 credentials not readable from Secret Manager; skipping manual bucket emptying." >&2
    return 0
  fi
  for b in "${buckets[@]}"; do
    echo "Emptying R2 bucket $b ..."
    AWS_ACCESS_KEY_ID="$key_id" AWS_SECRET_ACCESS_KEY="$secret" AWS_DEFAULT_REGION=auto \
      aws s3 rm "s3://$b" --recursive --endpoint-url "$r2_endpoint" || true
  done
}

destroy() { "$tf" -chdir="$root" destroy -auto-approve -input=false; }

if ! destroy; then
  echo "Destroy failed; cleaning up blockers and retrying once." >&2
  delete_pages_deployments
  empty_buckets
  destroy
fi

# ---- Verification --------------------------------------------------------------------------------
failures=0
check_empty() { # <label> <command...>
  local label="$1"; shift
  local found
  found="$("$@")"
  if [ -z "$found" ]; then
    echo "PASS  no $label"
  else
    echo "FAIL  $label still present: $(tr '\n' ' ' <<<"$found")"
    failures=$((failures + 1))
  fi
}
check_gone() { # <label> <url>
  local code
  code="$(cf -o /dev/null -w '%{http_code}' "$2")"
  if [ "$code" = "404" ]; then
    echo "PASS  no $1"
  else
    echo "FAIL  $1 still present or not verifiable (HTTP $code)"
    failures=$((failures + 1))
  fi
}

labels="labels.app=insta AND labels.env=$env_name"
check_empty "VM instances" gcloud compute instances list --project "$project" --filter "$labels" --format "value(name)"
check_empty "disks" gcloud compute disks list --project "$project" --filter "$labels" --format "value(name)"
check_empty "static IP addresses" gcloud compute addresses list --project "$project" --filter "$labels" --format "value(name)"
check_empty "Cloud SQL instances" gcloud sql instances list --project "$project" \
  --filter "settings.userLabels.app=insta AND settings.userLabels.env=$env_name" --format "value(name)"
for b in "${buckets[@]}"; do
  check_gone "R2 bucket $b" "$cf_api/r2/buckets/$b"
done
check_gone "Pages project $pages_project" "$cf_api/pages/projects/$pages_project"

if [ "$failures" -eq 0 ]; then
  echo "PASS: no billable resources of environment '$env_name' remain."
else
  echo "FAIL: $failures check(s) found remaining resources of environment '$env_name'."
  exit 1
fi
