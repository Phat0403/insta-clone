# Deployment

Every commit on `main` whose CI passes is deployed to the `demo` environment
([infrastructure](infrastructure.md)) by [`.github/workflows/deploy.yml`](../.github/workflows/deploy.yml).
Migrations run before the new release starts, the release is verified through the public hostnames,
and a release that fails verification is rolled back automatically.

## Pipeline

```
CI green on a push to main ─┐
Run workflow (commit SHA) ──┴─► prepare ── resolve the commit, read the running release over IAP SSH
                                   │       (an automatic run never replaces a newer release)
                    ┌──────────────┴──────────────┐
                    ▼                             ▼
                 images                       web-build
   api:<sha>, worker:<sha> in Artifact     npm run build with VITE_APP_VERSION=<short sha>,
   Registry (built only if missing)        VITE_API_BASE_URL=https://insta-api.<domain>
                    └──────────────┬──────────────┘
                                   ▼
                             compat-check ── running release boots on the new schema? (else stop)
                                   ▼
                            deploy-backend ── scripts/deploy.sh on the VM: migrate, then worker, then api
                                   ▼
                            verify-backend ── /api/v1/health UP with <short sha> within 3 min,
                                   │          else deploy.sh --rollback and re-verify
                                   ▼
                             publish-web ── wrangler pages deploy (previous deployment recorded)
                                   ▼
                              verify-web ── Playwright @smoke on https://insta.<domain> within 3 min,
                                   │        else Pages rollback and re-smoke
                                   ▼
                                summary ── attempted version, previous version, outcome
```

- **Versions:** images are tagged with the full commit SHA (tags are immutable in the registry);
  the API (`/api/v1/health`) and the web status page (`/status`) report the 7-character short SHA.
- **Serialized:** `concurrency: deploy-demo` without cancellation: a running deployment always
  finishes; of several waiting ones only the newest runs. On the VM, `deploy.sh` also holds a lock.
- **Order:** api and worker are verified before the web app is published, so a web build never
  talks to an older API than the one it was built for. The worker starts before the api because the
  api may create job types only the new worker handles.
- **Accepted downtime:** one VM, one container per service. While the new api container starts
  (tens of seconds) `https://insta-api.<domain>` answers 502. The verification steps tolerate it.

## Outcomes

The run summary shows one of these outcomes; the run fails for every outcome except the first two.

| Outcome | What happened | What is serving |
|---|---|---|
| succeeded | everything verified | new release |
| skipped: a newer release is already running | CI of an older commit finished last | unchanged |
| failed before migration (build / incompatible schema) | images, web build or compat-check failed | previous release, database untouched |
| failed before rollout (migration failed) | `deploy.sh` exit 10; Postgres rolled the failed migration back | previous release, schema unchanged |
| rolled back (api/worker ...) | new containers never became healthy (exit 20) or the public health check failed | previous api/worker (migrations stay applied) |
| rolled back (web smoke test failed ...) | the new web build failed the smoke test | previous web build, new API |
| rollback failed: manual action needed | the previous release did not come back either | see [Manual recovery](#manual-recovery) |

## On the VM

Everything lives under `/opt/insta` (root-owned):

| Path | Content |
|---|---|
| `<sha>/` | release bundle: `compose.prod.yaml` (+ overlays `compose.prod.*.yaml`), `Caddyfile`, `scripts/`, `otel-collector/`; the newest 5 plus current and previous are kept |
| `.env` (mode 600) | written by `scripts/render-env.sh` for the active release: `COMPOSE_FILE`, `COMPOSE_PROFILES`, `APP_IMAGE_TAG`, VM metadata, the `app-env` settings and every runtime secret |
| `certs/` (mode 600) | Cloudflare Origin CA certificate and key for Caddy |
| `release/current`, `release/previous`, `release/history` | full SHAs of the running and the previous release; one line per deployment and rollback |

```sh
gcloud compute ssh insta-demo --zone asia-southeast1-b --tunnel-through-iap
cd /opt/insta
sudo docker compose ps                  # caddy, valkey, worker, api (+ postgres in economy mode, + otel-collector with telemetry)
sudo docker compose logs -f --tail 100 api
cat release/current release/previous; tail release/history
```

Services ([`deploy/compose.prod.yaml`](../deploy/compose.prod.yaml)): Caddy publishes 80/443 and
routes only `/api/*` and `/v3/api-docs*` to the api; everything else (including `/actuator`) is 404
([`deploy/Caddyfile`](../deploy/Caddyfile)). Caddy sets `X-Forwarded-For` from Cloudflare's
`CF-Connecting-IP`, and the API trusts it because Caddy is a private-network proxy (only Cloudflare
can reach the VM). Valkey is a cache without persistence. `postgres` (profile `local-db`) runs only
in economy mode; `migrate` (profile `tools`) is the one-shot migration run. `otel-collector`
(overlay [`compose.prod.otel.yaml`](../deploy/compose.prod.otel.yaml), profile `otel`) ships
traces, metrics and every container's logs to Grafana Cloud once its credentials exist
([observability](observability.md#collector-on-the-vm)); `deploy.sh` starts it with Caddy and
Valkey but never fails or waits for it.

### Configuration

The api and worker run with Spring profile `cloud` ([api](../backend/api/src/main/resources/application-cloud.yaml),
[worker](../backend/worker/src/main/resources/application-cloud.yaml)): Flyway off, every setting
from environment variables, startup fails when a required one is missing. `render-env.sh` builds
them from the VM metadata ([contract](infrastructure.md#contract-with-deployment-vm-metadata)):

- `DB_HOST` (`db-host`, or `postgres` when `db-mode=local`), `DB_NAME`, `DB_USER`;
- the `app-env` lines: `APP_STORAGE_*`, `MEDIA_PUBLIC_BASE_URL`, `APP_WEB_ALLOWED_ORIGINS`,
  `AUTH_GOOGLE_CLIENT_ID`, `TRACING_SAMPLING_PROBABILITY`;
- every secret listed in `runtime-secrets` (the secrets labeled `runtime-env=true`), named without
  the environment prefix in upper snake case: `demo-db-password` → `DB_PASSWORD`,
  `demo-r2-access-key-id` → `R2_ACCESS_KEY_ID`, `demo-r2-secret-access-key` → `R2_SECRET_ACCESS_KEY`,
  `demo-auth-jwt-secret` → `AUTH_JWT_SECRET`. A new runtime secret needs only Terraform;
- the secrets listed in `optional-runtime-secrets` that have a value, named the same way
  (`demo-grafana-otlp-token` → `GRAFANA_OTLP_TOKEN`); one without a readable version is skipped with
  a notice instead of failing the deployment;
- `APP_TELEMETRY_EXPORT_ENABLED` and profile `otel`: `true`/added when the bundle has
  `compose.prod.otel.yaml` and `GRAFANA_OTLP_ENDPOINT`, `GRAFANA_INSTANCE_ID`, `GRAFANA_OTLP_TOKEN`
  are all set, otherwise `false` and the deploy log says `telemetry export off`.

The migration run is the API image with `SPRING_PROFILES_ACTIVE=cloud,migrate`: it starts only a
data source and Flyway, applies pending migrations and exits 0, or non-zero when one fails.

## First deployment

Prerequisites: the `demo` environment is applied ([infrastructure](infrastructure.md#bring-up)) and
you have `terraform`, `gcloud`, `gh` (logged in as a repository admin) and `jq`. Run from the
repository root in Git Bash/WSL with the [Terraform credentials](infrastructure.md#credentials-for-every-terraform-command)
exported.

1. **Google sign-in (optional):** set `google_client_id` in `infra/terraform/envs/demo/terraform.tfvars`
   and add `https://insta.<domain>` to the OAuth client's *Authorized JavaScript origins* (Google
   Auth Platform → Clients). Without it, "Continue with Google" stays off.
2. **Apply** (adds the JWT secret, the Pages deploy token and the deploy metadata):
   `terraform -chdir=infra/terraform/envs/demo apply`.
3. **GitHub environment:** `bash deploy/scripts/sync-github-config.sh demo`. It creates the environment
   `demo` (deployments from `main` only), sets the variables below and the secret
   `CLOUDFLARE_API_TOKEN`, then lists them.
4. **Deploy:** Actions → Deploy → Run workflow (branch `main`, `ref` empty). The compatibility
   check is skipped because nothing runs yet. Afterwards every green CI run on `main` deploys.
5. Check: `curl -s https://insta-api.<domain>/api/v1/health` shows the short SHA,
   `https://insta.<domain>/status` shows *Operational* with the same web version, and
   `curl -s -o /dev/null -w '%{http_code}' https://insta-api.<domain>/actuator/health` prints 404.

GitHub environment `demo` (re-run `sync-github-config.sh` after any Terraform change to these):

| Name | Kind | From Terraform |
|---|---|---|
| `GCP_PROJECT_ID`, `GCP_WORKLOAD_IDENTITY_PROVIDER`, `GCP_DEPLOYER_EMAIL` | variable | `project_id`, `workload_identity_provider`, `deployer_email` |
| `REGISTRY_URL`, `VM_NAME`, `VM_ZONE` | variable | `registry_url`, `vm_name`, `vm_zone` |
| `API_HOSTNAME`, `WEB_HOSTNAME`, `PAGES_PROJECT`, `CLOUDFLARE_ACCOUNT_ID` | variable | same names in lower case |
| `GOOGLE_CLIENT_ID` | variable (unset when empty) | `google_client_id` |
| `CLOUDFLARE_API_TOKEN` | secret | output `pages_deploy_token` |

GCP needs no secret: the workflow authenticates with Workload Identity Federation as the
`deployer` service account, which only `main` of this repository can use. Cloudflare has no
keyless federation for GitHub Actions, hence the one token, limited to Pages on this account.

## Database changes: expand/contract

The previous release must keep working on the new schema: it keeps serving while migrations run,
it is what a rollback restores, and browsers may still run the previous web build. Rules:

- A release only **adds**: new tables, nullable columns or columns with a default, new indexes
  (`CREATE INDEX CONCURRENTLY` in a migration of its own; Flyway runs it outside a transaction).
- **Renames, drops and type changes** take at least two releases: *expand* (add the new column/table,
  write both, read the new one with a fallback) → backfill the data → *contract* (drop the old one)
  once no running release reads it.
- **API changes are additive** too: new fields and endpoints; removing or changing one follows the
  same two-step pattern.
- Never edit a migration that has been deployed; never write down migrations.

Example, renaming `users.bio` to `users.about`:

| Release | Migration | Code |
|---|---|---|
| N | `ALTER TABLE users ADD COLUMN about text;` `UPDATE users SET about = bio;` | writes `bio` and `about`, reads `about` |
| N+1 | `ALTER TABLE users DROP COLUMN bio;` | uses only `about` |

**Automated check (`compat-check`):** before touching the live database, the workflow applies the
new release's migrations to a throwaway Postgres and starts the *running* release's API on it
(Hibernate `validate`), which must become ready within 90 s. It catches dropped or renamed tables
and columns the running release maps. It does not catch semantic breaks, e.g. a new `NOT NULL`
column without a default (old inserts fail at runtime) or changed meaning of a value: those are on
the written rules and on review of every migration. Run it locally with two images:

```sh
bash deploy/scripts/compat-check.sh <new-api-image> <running-api-image>   # 0 ok, 1 incompatible, 2 new migrations fail
```

## Redeploy or roll back by hand

Actions → Deploy → **Run workflow** from `main`, `ref` = the commit SHA (short or full) to deploy.
The same checks, migration and verification steps run; images missing from the registry are
rebuilt from that commit. Only commits on `main` are accepted.

Rolling back to a release older than the last *contract* migration fails its health check (it
expects the dropped column) and the automatic rollback restores the previous release. Only roll
back to releases after the last contract migration.

### Manual recovery

On the VM (`gcloud compute ssh ... --tunnel-through-iap`):

```sh
sudo bash /opt/insta/$(cat /opt/insta/release/current)/scripts/deploy.sh --rollback  # previous release again (no migrations)
sudo bash /opt/insta/<sha>/scripts/deploy.sh <sha>                                     # any release whose bundle is on the VM
```

`deploy.sh` exit codes: 0 done, 10 migration failed (nothing rolled out), 20 rollout failed and the
previous release was restored, 21 nothing could be restored, 30 no previous release recorded.
Web: Cloudflare dashboard → Workers & Pages → `insta-demo-web` → Deployments → *Rollback* on a
previous production deployment.

## Economy mode

With `cost_mode = "economy"` the VM metadata says `db-mode=local`: `render-env.sh` sets
`COMPOSE_PROFILES=local-db` and `DB_HOST=postgres`, so the same workflow starts the Postgres
container and migrates it. Switching modes moves data by hand: [runbook](runbooks/switch-cost-mode.md).

Memory limits (`mem_limit`) are sized for an e2-medium (4 GB); on an e2-small (2 GB) `render-env.sh`
lowers them automatically:

| Service | e2-medium | e2-small |
|---|---|---|
| api (heap 75 %) | 1200m | 640m |
| worker (heap 75 %) | 768m | 576m |
| valkey (`maxmemory`) | 320m (256mb) | 160m (128mb) |
| postgres (economy only) | 512m | 384m |
| caddy | 64m | 48m |
| otel-collector (profile `otel`) | 256m | 128m |
| migrate (one-shot) | 512m | 384m |

## Rotating credentials

- **Cloudflare Pages token:** `terraform -chdir=infra/terraform/envs/demo apply -replace=module.environment.cloudflare_account_token.pages_deploy`,
  then `bash deploy/scripts/sync-github-config.sh demo`. The old token is deleted by the apply.
- **JWT signing key:** `terraform ... apply -replace=module.environment.random_bytes.auth_jwt_secret`,
  then redeploy the running release (Run workflow with its SHA). Access tokens issued before stop
  working; web sessions recover through their refresh cookie.
- **R2 runtime credentials / database password:** replace the token or `random_password.db` the
  same way, then redeploy.
- **Grafana Cloud token:** add a new secret version, redeploy, disable the old version:
  [observability](observability.md#3-store-the-credentials).
