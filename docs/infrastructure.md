# Infrastructure

Everything that hosts the application is created by Terraform in [`infra/terraform/`](../infra/terraform/),
on GCP (compute, database, registry, secrets) and Cloudflare (DNS, CDN, R2, Pages). Terraform is
applied by the owner from their own machine; CI only checks the code (`.github/workflows/infra.yml`).
Deploying the application onto the VM: [deployment.md](deployment.md).

| Root | What | State prefix |
|---|---|---|
| `infra/terraform/bootstrap/` | Long-lived, ~free: APIs, state bucket, Workload Identity Federation + `deployer` service account, Artifact Registry `insta`, budgets | `bootstrap` |
| `infra/terraform/modules/environment/` | Everything billable for one environment (module, not applied directly) | - |
| `infra/terraform/envs/demo/` | The `demo` environment (`module "environment"`) | `envs/demo` |

All state lives in the versioned bucket `<project>-tfstate` (`instaclone-346341-tfstate`); the gcs
backend takes a lock per root, so a second concurrent apply fails to acquire it and changes nothing.
Every GCP resource of an environment carries the labels `app=insta`, `env=<env>`.

## Architecture

```
                         Cloudflare (zone <domain>, proxied, SSL "Full (strict)")
 browser ──HTTPS──► insta.<domain>      ──► Pages project insta-demo-web (static SPA)
         ──HTTPS──► insta-img.<domain>  ──► R2 bucket insta-demo-media (custom domain, CDN cached)
         ──HTTPS──► insta-api.<domain>  ──► VM static IP :443 (firewall: Cloudflare IPv4 ranges only)
                                                     │  Origin CA certificate (15 years) in Caddy
 GCP project, asia-southeast1                         ▼
 ┌─────────────── VPC insta-demo (10.10.0.0/24) ─────────────────────────────────────────┐
 │ VM insta-demo (e2-medium, Debian 12, Docker + compose, /opt/insta)                     │
 │   Caddy, api, worker, Valkey, OTel Collector [, Postgres container in economy mode]   │
 │   SSH only via IAP (35.235.240.0/20), OS Login                                        │
 │      │ private IP (Private Service Access)                                             │
 │      ▼                                                                                 │
 │ Cloud SQL insta-demo (Postgres 18, db-f1-micro, no public IP) [standard mode only]    │
 └────────────────────────────────────────────────────────────────────────────────────────┘
 Secret Manager demo-*      Artifact Registry insta (shared)     R2 bucket insta-demo-uploads (private)
 GitHub Actions (main) ──WIF──► deployer SA: push images, IAP SSH to the VM
```

## Hostnames

Derived from the `domain` and `hostname_prefix` (default `insta`) variables. All are single-level
subdomains, so Cloudflare's free Universal SSL certificate (`*.<domain>`) covers them.

| Environment | Web (Pages) | API (VM) | Images (R2) |
|---|---|---|---|
| `demo` | `insta.<domain>` | `insta-api.<domain>` | `insta-img.<domain>` |
| any other `<env>` | `insta-<env>.<domain>` | `insta-<env>-api.<domain>` | `insta-<env>-img.<domain>` |

For the owner's domain `phat.fyi`: `https://insta.phat.fyi`, `https://insta-api.phat.fyi`,
`https://insta-img.phat.fyi`. Other records in the zone are not touched.

## Prerequisites

1. **GCP project with billing.** Project `instaclone-346341`, linked to billing account
   `013ACC-9E99F7-C3464C` (currency VND). Your Google account must be project Owner and Billing
   Account Administrator (budgets are created on the billing account).
2. **Domain active on Cloudflare.** Buy or transfer a domain, add it to Cloudflare, switch its
   nameservers and wait until the zone status is *Active* (here: `phat.fyi`). Terraform refuses to
   plan otherwise ("Cloudflare zone <domain> not found or not active").
   The zone-wide settings SSL mode *Full (strict)* and *Always Use HTTPS* are managed by the `demo`
   environment; they affect every site on the domain.
3. **Cloudflare API token for Terraform.** Dashboard → Manage Account → Account API Tokens →
   Create (an *account-owned* token), with these permissions:

   | Scope | Permission |
   |---|---|
   | Account | Workers R2 Storage: Edit |
   | Account | Cloudflare Pages: Edit |
   | Account | Account Settings: Read |
   | Account | Account API Tokens: Edit (Terraform mints each environment's R2 runtime token) |
   | Zone `phat.fyi` | Zone: Read, DNS: Edit, Zone Settings: Edit, SSL and Certificates: Edit |

   Store it in `infra/.secrets/cloudflare.env` (gitignored) as `CLOUDFLARE_API_TOKEN=...`.
4. **CLIs:** `gcloud`, `terraform` >= 1.10 (the repo pins providers in `.terraform.lock.hcl`), `curl`,
   `jq`; optionally `aws` (teardown fallback, manual R2 checks). On Windows run every command below
   in Git Bash or WSL.
5. **Check credentials** (each must succeed):

   ```sh
   gcloud auth login && gcloud config set project instaclone-346341
   gcloud auth print-access-token >/dev/null && echo GCP OK
   set -a; . infra/.secrets/cloudflare.env; set +a
   curl -sS "https://api.cloudflare.com/client/v4/accounts/5d3bca134010854f888f3a56d7a185fb/tokens/verify" \
     -H "Authorization: Bearer $CLOUDFLARE_API_TOKEN" | jq .success
   ```

### Credentials for every Terraform command

```sh
export GOOGLE_OAUTH_ACCESS_TOKEN="$(gcloud auth print-access-token)"  # valid ~1 hour; re-export when it expires
set -a; . infra/.secrets/cloudflare.env; set +a                        # CLOUDFLARE_API_TOKEN
```

Application Default Credentials (`gcloud auth application-default login`) work too. The google
provider sends `instaclone-346341` as quota project (`user_project_override`), which the Billing
Budget API requires for user credentials.

## Bring-up

### 1. Bootstrap (once)

The state bucket is created by bootstrap itself, so its first apply uses local state and then
migrates it into the bucket.

```sh
cd infra/terraform/bootstrap
cp terraform.tfvars.example terraform.tfvars          # project, billing account, owner email
printf 'terraform {\n  backend "local" {}\n}\n' > local_override.tf   # gitignored, first apply only
terraform init
terraform apply
bucket="$(terraform output -raw state_bucket)"         # instaclone-346341-tfstate
rm local_override.tf
terraform init -migrate-state -backend-config="bucket=$bucket"   # answer "yes" to copy the state
rm -f terraform.tfstate terraform.tfstate.backup       # leftovers; the state is now in the bucket
terraform plan                                         # expect: No changes
gcloud storage ls -a "gs://$bucket/bootstrap/"         # versioned default.tfstate objects
```

Later sessions only need `terraform init -backend-config="bucket=instaclone-346341-tfstate"`.
Outputs: `state_bucket`, `registry_url`, `workload_identity_provider`, `deployer_email`.

### 2. Demo environment

```sh
cd infra/terraform/envs/demo
cp terraform.tfvars.example terraform.tfvars          # project, domain, Cloudflare account, cost_mode
terraform init -backend-config="bucket=instaclone-346341-tfstate"
terraform plan
terraform apply
terraform output environment
```

The R2 runtime credentials are minted by Terraform (no manual step): an account-owned Cloudflare
token named `insta-<env>-r2-runtime`, limited to *Workers R2 Storage Bucket Item Read/Write* on the
environment's two buckets. Its S3 access key id (the token id) and secret access key (SHA-256 of the
token value) are stored as `<env>-r2-access-key-id` and `<env>-r2-secret-access-key`.

Likewise the deployment's Cloudflare token `insta-<env>-pages-deploy` (*Pages Read/Write* on the
account, nothing else) is the sensitive output `pages_deploy_token`;
`deploy/scripts/sync-github-config.sh` stores it as the GitHub environment secret
`CLOUDFLARE_API_TOKEN` ([deployment](deployment.md#first-deployment)). Set `google_client_id` in
`terraform.tfvars` to enable "Continue with Google" in the deployed app.

### Rollback

`terraform apply` of the previous commit. Full reset: teardown, then apply again.

## What an environment contains

- **Network:** VPC `insta-<env>` with one subnet; firewall allows tcp/80,443 only from Cloudflare's
  IPv4 ranges (read from Cloudflare on every apply, so re-apply occasionally to pick up changes)
  and tcp/22 only from the IAP range `35.235.240.0/20`. Everything else is denied.
- **VM** `insta-<env>`: Debian 12, 20 GB pd-balanced, Shielded VM, OS Login, project SSH keys
  blocked, static IP. The startup script (every boot, idempotent) installs Docker Engine + Compose
  plugin, caps container logs at 5 x 10 MB and creates `/opt/insta`. Its log:
  `sudo journalctl -u google-startup-scripts.service`.
  SSH: `gcloud compute ssh insta-demo --zone asia-southeast1-b --tunnel-through-iap`.
- **VM service account** `insta-<env>-vm`: reads this environment's secrets and pulls images.
- **Deployer** (bootstrap): pushes images, IAP tunnel, `compute.viewer`; per environment
  `compute.osAdminLogin` on the VM and `iam.serviceAccountUser` on the VM's service account. It
  cannot read secrets or change infrastructure, IAM, billing or the database.
- **Cloud SQL** (standard mode) `insta-<env>`: Postgres 18, Enterprise `db-f1-micro`, 10 GB SSD
  auto-resize, private IP only, daily backups 02:00 (Vietnam) kept 7, no PITR, database and user
  `insta`. `deletion_protection` defaults to `false` so teardown is one command.
- **Secrets** `<env>-db-password`, `<env>-r2-access-key-id`, `<env>-r2-secret-access-key`,
  `<env>-auth-jwt-secret` (48 random bytes, base64) (label `runtime-env=true`: injected into
  containers) and `<env>-origin-tls-cert`, `<env>-origin-tls-key` (Caddy). Generated values are also
  in Terraform state, which is why the state bucket is private, versioned and readable only by
  project owners. `<env>-grafana-otlp-endpoint`, `<env>-grafana-instance-id`,
  `<env>-grafana-otlp-token` (label `runtime-env=true`, optional) are created empty: the owner adds
  the Grafana Cloud values with `gcloud secrets versions add`, so they never enter the state, and
  deployments run without telemetry until then ([observability](observability.md#grafana-cloud-setup-owner-once-per-environment)).
- **Cloudflare:** proxied `A` record for the API hostname, Origin CA certificate for it, R2 bucket
  `insta-<env>-media` on the image hostname (no `r2.dev` URL, no listing, CORS: GET/HEAD/PUT from the
  web origin with `Content-Type`, `Content-Length`, `Cache-Control`), private R2 bucket
  `insta-<env>-uploads` (no public access, CORS: presigned PUT from the web origin), Pages project
  `insta-<env>-web` (direct upload, production branch `main`) on the web hostname.

### Contract with deployment (VM metadata)

The deploy scripts read these instance metadata keys
(`curl -H 'Metadata-Flavor: Google' http://metadata.google.internal/computeMetadata/v1/instance/attributes/<key>`):

| Key | Value |
|---|---|
| `environment` | environment name |
| `db-mode` | `cloudsql` (standard) or `local` (economy: start the Postgres container) |
| `db-host`, `db-name`, `db-user` | Cloud SQL private IP (empty in economy), `insta`, `insta` |
| `secret-prefix` | `<env>-` |
| `registry-url` | `asia-southeast1-docker.pkg.dev/instaclone-346341/insta` |
| `web-hostname`, `api-hostname`, `img-hostname` | the three hostnames |
| `media-bucket`, `uploads-bucket` | R2 bucket names |
| `app-env` | dotenv lines for api and worker: `APP_STORAGE_ENDPOINT`, `APP_STORAGE_PUBLIC_ENDPOINT`, `APP_STORAGE_REGION=auto`, `APP_STORAGE_PATH_STYLE=true`, `APP_STORAGE_BUCKET`, `APP_STORAGE_UPLOADS_BUCKET`, `MEDIA_PUBLIC_BASE_URL`, `APP_WEB_ALLOWED_ORIGINS` (the web origin), `AUTH_GOOGLE_CLIENT_ID` (variable `google_client_id`, may be empty), `TRACING_SAMPLING_PROBABILITY` (variable `tracing_sampling_probability`, default 1) |
| `runtime-secrets` | space-separated ids of the required `runtime-env=true` secrets (the VM's identity may read them but not list secrets); each becomes an env var without the `<env>-` prefix, e.g. `DB_PASSWORD`, `AUTH_JWT_SECRET` |
| `optional-runtime-secrets` | the same for the optional ones whose values the owner adds by hand (`<env>-grafana-*` → `GRAFANA_OTLP_ENDPOINT`, `GRAFANA_INSTANCE_ID`, `GRAFANA_OTLP_TOKEN`); skipped while they have no version |

The same values (no secrets) are in `terraform output environment`; the Pages deploy token is the
separate sensitive output `pages_deploy_token`.

## Cost

Estimated monthly cost, USD, on-demand prices in asia-southeast1, low traffic. Source: design
estimate of 2026-12-13; **re-check in the GCP pricing calculator and update the date here**.

| Item | standard | economy |
|---|---|---|
| VM (`e2-medium` / `e2-small`) | ~27-30 | ~14-15 |
| 20 GB balanced disk | ~2.5 | ~2.5 |
| Static external IPv4 (in use) | ~3.7 | ~3.7 |
| Cloud SQL `db-f1-micro` + 10 GB SSD + backups | ~10-12 | 0 |
| Registry, secrets, egress | ~1-2 | ~1-2 |
| Cloudflare (DNS, CDN, Pages, R2 within free tier) | 0 | 0 |
| **Total** | **~35-45 (~0.9-1.2M VND)** | **~15-20 (~0.4-0.5M VND)** |

Bootstrap alone (state bucket, registry with <= 10 images per app, budgets) costs cents per month.
The domain is paid separately.

### Before 2027-01-02 (credit expiry)

The ~8,000,000 VND credit expires on **2027-01-02**; afterwards every resource is paid with real
money. A budget cannot fire on a date, so do this before then:

- [ ] Open Billing → Reports for `instaclone-346341`, group by service, and note the current
      monthly burn (credits excluded).
- [ ] Decide: **keep standard** (~0.9-1.2M VND/month), **switch to economy** (~0.4-0.5M VND/month,
      [runbook](runbooks/switch-cost-mode.md)) or **tear down** (~0, `infra/scripts/teardown.sh demo`).
- [ ] Apply the decision and check the next day's cost in the billing report.
- [ ] If keeping it running, adjust `monthly_budget` in bootstrap to the expected real spend.

### Budgets

Bootstrap creates two budgets on the billing account, scoped to the project, emailing the owner
through a Cloud Monitoring email channel:

- **insta gross monthly spend (credits excluded)**: `monthly_budget` (default 1,200,000 VND),
  alerts at 50 %, 90 %, 100 % of actual spend and 100 % of forecast. Shows the real burn even while
  credit pays.
- **insta REAL MONEY charged (spend after credits)**: `net_spend_threshold` (default 25,000 VND),
  alert at 100 %. Fires as soon as costs are no longer covered by credit.

Budgets themselves only alert. The **hard cap** is the billing guard
(`bootstrap/billing_guard.tf`, code in `bootstrap/billing-guard/`): the net budget publishes every
update to the Pub/Sub topic `billing-guard`, and a Cloud Function unlinks billing from the project
as soon as the net cost (after credits) passes `net_spend_threshold`. That stops every billable
resource in the project (VMs and Cloud SQL stop; disks, data and secrets are kept for a while).
Budget data lags usage by a few hours, so the cap can overshoot by that much usage (cents at this
size). To restore after it fired: re-link the billing account in the console (Billing → Account
management → the project), then start the VM and Cloud SQL instance.

Check that it is wired (safe: below the cap, so nothing is disabled):

```sh
gcloud pubsub topics publish billing-guard --project=<project> \
  --message='{"budgetDisplayName":"insta REAL MONEY charged (spend after credits)","costAmount":0,"budgetAmount":25000}'
gcloud logging read 'resource.labels.service_name=billing-guard' --project=<project> --limit=3 --freshness=10m
# expect: "Under the cap: real spend 0 <= 25000."
```

Cloudflare (DNS, CDN, Pages, R2) stays within its free tiers at demo traffic; R2 bills only above
10 GB stored or 1 million writes a month.

## Teardown

```sh
infra/scripts/teardown.sh demo     # type "demo" to confirm; anything else deletes nothing
```

The root must be initialised (`terraform init -backend-config=...`) and the credentials exported. The
script runs `terraform destroy` (R2 buckets are emptied by the destroy because they are created with
`force_destroy`; if the destroy fails it deletes the Pages deployments and empties the buckets with
the aws CLI, then retries once), then checks by label/name that no VM, disk, static IP, Cloud SQL
instance, R2 bucket or Pages project of the environment remains and prints PASS/FAIL. Bootstrap
survives. Data is lost: take a `pg_dump` first if needed (see the cost-mode runbook).

## Adding an environment (e.g. `loadtest`)

1. Copy `infra/terraform/envs/demo` (without `.terraform/` and `terraform.tfvars`) to
   `infra/terraform/envs/loadtest`. In its `main.tf` set the backend `prefix = "envs/loadtest"` and,
   in the module block, `environment_name = "loadtest"` and `manage_zone_settings = false` (demo owns
   the zone-wide settings), plus anything that differs (e.g. `machine_type`).
2. `terraform init -backend-config="bucket=instaclone-346341-tfstate"`, `terraform apply`.
3. Hostnames become `insta-loadtest.`, `insta-loadtest-api.`, `insta-loadtest-img.<domain>`; resources
   are named `insta-loadtest-*`; `terraform plan` in `envs/demo` still shows no changes.
4. Remove it with `infra/scripts/teardown.sh loadtest`, then delete the directory.

## CI check

`.github/workflows/infra.yml` runs on pull requests touching `infra/**`: `terraform fmt -check
-recursive`, `init -backend=false` + `validate` for bootstrap, the module and every env root, and
`tflint`. It uses no credentials and is not a required check (path-filtered).
