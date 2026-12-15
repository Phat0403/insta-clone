#!/usr/bin/env bash
# Copies an environment's Terraform outputs into the GitHub environment the deployment workflow
# uses (docs/deployment.md): creates the environment (deployments from main only), sets its
# variables and the secret CLOUDFLARE_API_TOKEN (the Pages deploy token Terraform minted). Values
# go straight from Terraform to gh; nothing is printed except variable names.
#
# Usage (repository root, after `terraform apply`, with the Terraform credentials exported):
#   deploy/scripts/sync-github-config.sh [env]      # env defaults to demo
# Needs: terraform (root initialised), gh (logged in as a repository admin), jq.
set -euo pipefail

env_name=${1:-demo}
root=infra/terraform/envs/$env_name
terraform=${TERRAFORM:-terraform}

[ -d "$root" ] || { echo "no Terraform root $root" >&2; exit 1; }
repo=$(gh repo view --json nameWithOwner --jq .nameWithOwner)
outputs=$("$terraform" -chdir="$root" output -json environment)
output() { jq -er --arg key "$1" '.[$key] // empty' <<<"$outputs"; }

echo "GitHub environment $env_name in $repo (deployments from main only)"
gh api --method PUT "repos/$repo/environments/$env_name" \
  -F 'deployment_branch_policy[protected_branches]=false' \
  -F 'deployment_branch_policy[custom_branch_policies]=true' >/dev/null
if ! gh api "repos/$repo/environments/$env_name/deployment-branch-policies" \
  --jq '.branch_policies[] | select(.type == "branch") | .name' | grep -qx main; then
  gh api --method POST "repos/$repo/environments/$env_name/deployment-branch-policies" \
    -f name=main -f type=branch >/dev/null
fi

set_variable() {
  gh variable set "$1" --env "$env_name" --repo "$repo" --body "$2" </dev/null
}

# GitHub variable <- Terraform output key (each must be non-empty).
while read -r name key; do
  value=$(output "$key") || { echo "Terraform output environment.$key is empty or missing" >&2; exit 1; }
  set_variable "$name" "$value"
done <<'EOF'
GCP_PROJECT_ID project_id
GCP_WORKLOAD_IDENTITY_PROVIDER workload_identity_provider
GCP_DEPLOYER_EMAIL deployer_email
REGISTRY_URL registry_url
VM_NAME vm_name
VM_ZONE vm_zone
API_HOSTNAME api_hostname
WEB_HOSTNAME web_hostname
PAGES_PROJECT pages_project
CLOUDFLARE_ACCOUNT_ID cloudflare_account_id
EOF

# Public OAuth client ID baked into the web build; empty keeps "Continue with Google" off.
google_client_id=$(jq -r '.google_client_id // ""' <<<"$outputs")
if [ -n "$google_client_id" ]; then
  set_variable GOOGLE_CLIENT_ID "$google_client_id"
elif gh variable list --env "$env_name" --repo "$repo" --json name --jq '.[].name' | grep -qx GOOGLE_CLIENT_ID; then
  gh variable delete GOOGLE_CLIENT_ID --env "$env_name" --repo "$repo"
fi

"$terraform" -chdir="$root" output -raw pages_deploy_token |
  gh secret set CLOUDFLARE_API_TOKEN --env "$env_name" --repo "$repo"

echo "Variables of $env_name:"
gh variable list --env "$env_name" --repo "$repo"
echo "Secrets of $env_name:"
gh secret list --env "$env_name" --repo "$repo"
