#!/usr/bin/env sh
# Creates or updates the "main" branch ruleset from main-ruleset.json:
# pull requests required, CI checks backend/web/e2e must pass, no force push or deletion.
#
# Usage: scripts/github/apply-branch-ruleset.sh [owner/repo]   (default: the current gh repo)
#
# GitHub enforces rulesets on private repositories only with GitHub Pro/Team; on the Free plan
# the repository must be public. Requires an authenticated GitHub CLI with admin rights on the repo.
set -eu

repo="${1:-$(gh repo view --json nameWithOwner --jq .nameWithOwner)}"
ruleset_file="$(dirname "$0")/main-ruleset.json"
ruleset_id="$(gh api --method GET "repos/$repo/rulesets" --jq '.[] | select(.name == "main") | .id' 2>/dev/null || true)"

if [ -n "$ruleset_id" ]; then
  gh api --method PUT "repos/$repo/rulesets/$ruleset_id" --input "$ruleset_file" --jq '"updated ruleset \(.id) (\(.enforcement))"'
else
  gh api --method POST "repos/$repo/rulesets" --input "$ruleset_file" --jq '"created ruleset \(.id) (\(.enforcement))"'
fi
