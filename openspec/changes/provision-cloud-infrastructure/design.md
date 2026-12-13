# Design

## Context

Hosting is fixed by the project plan: GCP `asia-southeast1`, one `e2-medium` VM running Docker Compose (Caddy, api, worker, Valkey, OTel Collector), Cloud SQL Postgres on the smallest shared-core tier, Artifact Registry; Cloudflare for DNS/CDN, R2 and Pages; Terraform for both providers with GCS remote state and a Terraform-managed billing budget; GitHub Actions authenticates through Workload Identity Federation. Today is 2026-12-13; the ~8,000,000 VND credit expires 2027-01-02, so in about three weeks the demo starts costing real money. The owner applies Terraform from their own machine; there is no platform team.

## Goals / Non-Goals

**Goals:**
- Two-step bring-up (bootstrap once, then environment) and one-command teardown.
- An environment module reusable for the temporary load-test stack (`add-feed-load-tests`).
- Cost that is visible, alerted and reducible.

**Non-Goals:**
- Anything deployed onto the VM (compose files, Caddy, images, migrations) - owned by `add-continuous-deployment`; the VM is delivered with Docker installed and an empty `/opt/insta`.
- Telemetry configuration and its secret - owned by `add-observability-baseline`.
- High availability, multi-zone, autoscaling, multi-region (explicitly out of scope in the plan).
- Applying Terraform from CI (see D9).

## Decisions

### D1. Layout: bootstrap stack + environment module + env roots
```
infra/terraform/
  bootstrap/            # long-lived, ~free: APIs, state bucket, WIF, deployer SA, Artifact Registry, budgets
  modules/environment/  # everything billable for one environment
  envs/demo/            # root: module "environment" { name = "demo", ... }, backend prefix envs/demo
  monitoring/           # reserved: Grafana Cloud alerts/dashboards/synthetic checks (add-slo-alerts)
infra/scripts/teardown.sh
```
Bootstrap is first applied with local state, then migrated into the bucket it created (`terraform init -migrate-state`, prefix `bootstrap`). Each env root has its own state prefix, so `envs/loadtest` (added later) is fully isolated. Alternative: Terraform workspaces in one root - rejected; separate roots make the "which env am I destroying" question explicit and let the load-test root differ (e.g. bigger VM). Artifact Registry lives in bootstrap so all environments share images and teardown of an environment does not delete release history; the repository has immutable tags enabled so a version tag can never be repointed.

### D2. Providers and versions
`hashicorp/google` (latest 7.x at implementation), `cloudflare/cloudflare` (v5.x), `hashicorp/random`, `hashicorp/tls`; versions pinned in `versions.tf`, `.terraform.lock.hcl` committed. Terraform >= 1.10. Cloudflare credentials via `CLOUDFLARE_API_TOKEN` env var (token scoped to the zone: DNS edit, Zone Settings edit, SSL and Certificates edit; account: R2 edit, Pages edit). GCP via the owner's `gcloud auth application-default login`.

### D3. Domain input and hostnames
Variables `domain` (required, no default) and `environment_name`. The zone is looked up with a `cloudflare_zone` data source filtered by name; a `precondition`/`check` on its status fails the plan with "Cloudflare zone <domain> not found or not active". Hostnames: `demo` -> `app.`, `api.`, `img.<domain>`; any other environment -> `<env>-app.`, `<env>-api.`, `<env>-img.<domain>` (single-level subdomains so Cloudflare's free Universal SSL certificate covers them). Prerequisite documented: buy/transfer a domain, add it to Cloudflare, switch nameservers, wait for the zone to become active.

### D4. Network and VM
Custom VPC + one subnet in `asia-southeast1`. Firewall: allow tcp/80,443 from `cloudflare_ip_ranges` (IPv4) only; allow tcp/22 from IAP range `35.235.240.0/20`; default deny. VM: `e2-medium` (economy default `e2-small`, overridable), Debian 12, 20 GB `pd-balanced`, Shielded VM, OS Login enabled, no project SSH keys, static external IPv4, `allow_stopping_for_update = true`. A startup script (idempotent) installs Docker Engine + compose plugin from Docker's apt repo, enables log rotation for containers, creates `/opt/insta`. Metadata `db-mode` (`cloudsql` | `local`), `db-host` (Cloud SQL private IP, or empty in economy mode), `environment` and the public hostnames are read by the deploy scripts. VM service account roles: `secretmanager.secretAccessor` on this environment's secrets only, `artifactregistry.reader` on the repository. Alternative: Container-Optimized OS - rejected; no supported Compose plugin and harder for a junior to debug.

### D5. Database
Standard mode: Cloud SQL for PostgreSQL, Enterprise edition, `db-f1-micro`, 10 GB SSD with auto-resize, single zone, private IP only via Private Service Access on the VPC (`google_service_networking_connection` with `deletion_policy = "ABANDON"` so teardown does not hang), automated daily backups retained 7 days, point-in-time recovery off (cost), database `insta`, user `insta` with a `random_password` stored in Secret Manager. Major version: same as local compose/Testcontainers (newest offered by Cloud SQL, expected 18). `deletion_protection` is a variable defaulting to `false` so teardown works in one command; this is a deliberate trade-off for a demo whose data is synthetic. Alternative: public IP + Cloud SQL Auth Proxy - rejected; private IP is simpler at runtime and has no public attack surface.

### D6. Cost modes and cost model
`cost_mode` variable: `standard` (Cloud SQL, `e2-medium`) or `economy` (no Cloud SQL / no PSA, default `e2-small`, `db-mode=local` so CD starts a Postgres container with a named volume on the VM disk). Estimated monthly cost (USD, on-demand, asia-southeast1, to be re-checked in the GCP pricing calculator during task 6.1 and written to `docs/infrastructure.md`):

| Item | standard | economy |
|---|---|---|
| VM (`e2-medium` / `e2-small`) | ~27-30 | ~14-15 |
| 20 GB balanced disk | ~2.5 | ~2.5 |
| Static external IPv4 (in use) | ~3.7 | ~3.7 |
| Cloud SQL `db-f1-micro` + 10 GB SSD + backups | ~10-12 | 0 |
| Registry, secrets, egress (low traffic) | ~1-2 | ~1-2 |
| Cloudflare (DNS, CDN, Pages, R2 within free tier) | 0 | 0 |
| **Total** | **~35-45 (~0.9-1.2M VND)** | **~15-20 (~0.4-0.5M VND)** |

Domain registration is paid separately by the owner. Moving between modes is a runbook (`docs/runbooks/switch-cost-mode.md`): put the app in maintenance (stop api/worker), `pg_dump` from the current database via the VM, apply the new mode, start the target database, `pg_restore`, redeploy, verify health; the old Cloud SQL instance is only destroyed after the restore is verified (two applies). Economy mode has no managed backups; the runbook documents a manual `pg_dump` to the owner's machine. A further step down is teardown (cost ~0).

### D7. Credit expiry decision
`docs/infrastructure.md` contains a "Before 2027-01-02" checklist: check current burn in the billing report, choose keep-standard / economy / teardown, and apply it. Rationale: a budget alert cannot fire on a date, so the date is documented and the net-spend budget (D8) is the automatic safety net that fires the moment credit stops covering costs.

### D8. Budgets
Two `google_billing_budget` resources on the billing account (variable `billing_account_id`, currency variable matching the account, e.g. VND), scoped to the project, emailing via a Monitoring email notification channel (`owner_email` variable): (1) gross budget, credits excluded, amount `monthly_budget` (default 1,200,000 VND), thresholds 50/90/100% actual + 100% forecast - shows real burn even while credit pays; (2) net budget, all credits included, small amount (default 25,000 VND ~ 1 USD), threshold 100% - fires when real money is charged. Budgets alert only; they do not cap spend (documented).

### D9. Workload Identity Federation and deployer identity
Bootstrap creates a WIF pool + OIDC provider for `https://token.actions.githubusercontent.com` with attribute mapping (`repository`, `repository_id`, `ref`) and `attribute_condition` requiring the numeric `repository_id` of `Phat0403/insta-clone` and `ref == refs/heads/main` (numeric id defends against repo-rename squatting). Service account `deployer` with `iam.workloadIdentityUser` for that principal set and only: `artifactregistry.writer` on the repository, `iap.tunnelResourceAccessor`, and (granted in the env module, per instance) `compute.osAdminLogin` + `iam.serviceAccountUser` on the VM's service account, plus `compute.viewer` to resolve the instance. No service account keys are ever created; a verification step lists user-managed keys and expects none (an org policy is not assumed because a personal project may have no organization). Terraform itself is applied by the owner locally, not from CI - rejected alternative: CI-applied Terraform needs a near-owner identity in GitHub, a large blast radius for a solo project.

### D10. Secrets
Secret Manager secrets per environment, prefixed `<env>-`, with label `runtime-env=true` on those the deploy scripts inject as environment variables (all except the TLS pair): `db-password` (value generated by Terraform), `origin-tls-cert` and `origin-tls-key` (from `tls_private_key` + `cloudflare_origin_ca_certificate`, 15-year validity), `r2-access-key-id` and `r2-secret-access-key` (containers created by Terraform; values added by the owner with `gcloud secrets versions add` from an R2 token created in the Cloudflare dashboard, scoped to the environment's bucket). Generated values therefore exist in Terraform state; accepted because the state bucket is private, versioned and only the owner can read it. Alternative: let Terraform mint the R2 token - rejected; requires the Terraform token to have token-creation permission.

### D11. Cloudflare resources
Proxied `A` record for the API hostname -> VM static IP. Zone setting SSL mode `strict` and "Always Use HTTPS" on (note: zone-wide; documented for owners hosting other sites on the domain). R2 bucket `insta-<env>-media` (location hint APAC) with a custom domain on the image hostname (public read only through that domain, `r2.dev` URL disabled, no listing), CORS allowing `PUT`/`GET` from the web origin with `Content-Type` header. Pages project `insta-<env>-web` (direct upload, production branch `main`) with the web hostname as custom domain; CD uploads builds with Wrangler.

### D12. Teardown
`infra/scripts/teardown.sh <env>` (bash; Windows users run it in Git Bash or WSL): prompt to type the env name; empty the R2 bucket with `aws s3 rm --recursive --endpoint-url <r2>` using the R2 secret; `terraform -chdir=infra/terraform/envs/<env> destroy -auto-approve`; then verify with `gcloud compute instances list`, `gcloud compute disks list`, `gcloud compute addresses list`, `gcloud sql instances list` filtered by env label that nothing remains and print a PASS/FAIL summary. Bootstrap (state bucket, WIF, registry with <= 10 images per app, budgets) intentionally survives; its cost is cents per month. All resources carry labels `app=insta`, `env=<env>`.

### D13. Infrastructure CI check
`.github/workflows/infra.yml`, on `pull_request` with `paths: infra/**`: `terraform fmt -check -recursive`, then `terraform init -backend=false` + `terraform validate` for bootstrap, module and each env root, plus `tflint`. No credentials. Not a required check (path-filtered workflows cannot be required without blocking unrelated PRs).

## Risks / Trade-offs

- [Credit expires before the owner decides] -> Net-spend budget alert (D8) + documented checklist (D7); economy and teardown are one apply / one command.
- [`e2-small` (2 GB) is tight for api + worker + Valkey + Postgres + collector] -> Economy keeps the machine type overridable; heap sizes set per container in CD; documented fallback to `e2-medium` economy (~30 USD).
- [Teardown destroys data] -> Confirmation prompt; runbook includes optional `pg_dump` first; demo data is synthetic and regenerable.
- [PSA connection deletion blocks destroy] -> `deletion_policy = "ABANDON"`.
- [Cloudflare IP ranges change] -> Ranges read from the provider data source on every apply; a periodic re-apply refreshes them (documented).
- [Zone-wide SSL settings affect other sites on the domain] -> Documented prerequisite; owner can use a dedicated domain.
- [Pages project deletion fails with many deployments] -> Teardown script falls back to deleting deployments via Wrangler before destroy, documented in the script.
- [Secrets in Terraform state] -> Private versioned bucket, uniform bucket-level access, owner-only IAM.

## Migration Plan

1. Owner meets prerequisites (GCP project + billing, Cloudflare zone active, tokens, CLIs).
2. Apply `bootstrap` (local state) -> migrate its state into the GCS bucket.
3. Apply `envs/demo` in `standard` mode; add R2 secret values; verify outputs.
4. Rollback: `terraform apply` of the previous commit; full reset: teardown and re-apply.

## Open Questions

- None that affect specs or tasks; exact prices are re-measured in task 6.1.
