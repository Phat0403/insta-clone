# Proposal

## Why

The walking skeleton only runs on a laptop. To be a live, linkable demo it needs hosting on GCP (compute, database, image registry) and Cloudflare (DNS, CDN, object storage, web hosting), created reproducibly from code so it can be rebuilt, cloned for load tests and torn down. The GCP credit (~8,000,000 VND) expires on 2027-01-02, after which the demo costs real money every month, so cost visibility, a cheaper mode and a one-command teardown are needed from day one, not as an afterthought.

## What Changes

- Add Terraform under `infra/terraform/` managing both GCP (`google`) and Cloudflare (`cloudflare`) providers, with remote state in a versioned GCS bucket.
- A long-lived `bootstrap` stack: required GCP APIs, the state bucket, Workload Identity Federation for GitHub Actions with a least-privilege deployer service account, the Artifact Registry repository with an image cleanup policy, and billing budgets with email alerts.
- A reusable `environment` module and a `demo` environment instantiating it: VPC + firewall (HTTP(S) only from Cloudflare, SSH only through IAP), one `e2-medium` Debian VM with a static IP and Docker installed, Cloud SQL Postgres (smallest shared-core tier, private IP only, automated backups), Secret Manager secrets, Cloudflare DNS records for `insta.`, `insta-api.`, `insta-img.<domain>` (prefix configurable), TLS origin certificate, an R2 media bucket served on `insta-img.<domain>`, a private R2 uploads bucket, a Terraform-minted R2 access token limited to the environment's buckets, and a Cloudflare Pages project on `insta.<domain>`.
- The custom domain is an input variable; owning the domain and having its zone active on Cloudflare is a documented prerequisite.
- A `cost_mode` switch: `standard` (Cloud SQL, `e2-medium`) and `economy` (no Cloud SQL, Postgres container on a smaller VM), plus a runbook to move data between modes.
- One-command teardown script that empties the R2 buckets, destroys the environment and verifies nothing billable remains.
- Cost documentation: monthly cost per mode, credit expiry date and the decision to take before it.
- A CI workflow that format-checks and validates the Terraform code on pull requests touching `infra/`.

## Capabilities

### New Capabilities

- `cloud-infrastructure`: Reproducible provisioning, security boundaries, cost controls and teardown of the cloud environments that host the application.

### Modified Capabilities

(none)

## Impact

- Dependencies on earlier changes: `bootstrap-project-skeleton` (repository layout, container images to host, Postgres major version to match).
- Unblocks: `add-continuous-deployment` (VM, registry, WIF identity, Pages project), `add-observability-baseline` (VM to run the collector, secret storage), `add-media-upload` (R2 bucket, `insta-img.<domain>`), `add-feed-load-tests` (reusable environment module for a separate load-test stack).
- New files: `infra/terraform/{bootstrap,modules/environment,envs/demo}/`, `infra/scripts/teardown.sh`, `.github/workflows/infra.yml`, `docs/infrastructure.md`, `docs/runbooks/switch-cost-mode.md`.
- External systems and prerequisites (owner): GCP project with billing account linked, a domain whose zone is active on Cloudflare, an account-owned Cloudflare API token for Terraform (including "Account API Tokens: Edit", so Terraform mints the runtime R2 token), local `gcloud`, `terraform`, `curl` and `jq` (optionally `aws`).
- Cost: real recurring spend after 2027-01-02 (see design.md - Cost model).
