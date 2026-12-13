# Proposal

## Why

With CI (change 2) and the cloud environment (change 3) in place, shipping still requires manual, error-prone steps, and nothing protects the live demo from a bad release or an incompatible database migration. Continuous deployment that runs migrations safely before rollout, verifies the release with a smoke test and rolls back automatically completes the walking skeleton and demonstrates production-grade release engineering.

## What Changes

- Add a GitHub Actions deployment workflow triggered when CI succeeds on `main`, plus a manual trigger to deploy any earlier commit (redeploy / manual rollback).
- Build and publish `api` and `worker` images to Artifact Registry tagged with the commit SHA (rebuilt from the commit if no longer in the registry), and build the web app with the API URL and version baked in.
- Add the production runtime on the VM: `deploy/compose.prod.yaml` (Caddy, api, worker, Valkey, and a Postgres container only in economy mode), a Caddyfile using the Cloudflare origin certificate, and deploy scripts that render runtime configuration from Secret Manager.
- Run database migrations as a separate one-shot step before the application rollout; a failing migration aborts the deployment while the old version keeps serving.
- Enforce the expand/contract rule with an automated pre-deploy check that the currently deployed release still starts against the new schema; document the expand/contract migration rules.
- Post-deploy smoke tests for the API (health + version) and web (status page shows new version and API operational); automatic rollback of api/worker and of the web deployment when they fail.
- Serialized deployments, a release record on the VM, and a deployment summary in each workflow run.
- `docs/deployment.md`: pipeline overview, expand/contract rules, manual rollback, first deploy.

## Capabilities

### New Capabilities

- `continuous-deployment`: How verified commits become the running release - artifact versioning, migration ordering and compatibility, rollout, verification, rollback and manual redeploys.

### Modified Capabilities

(none)

## Impact

- Dependencies on earlier changes: `add-ci-pipeline` (deploys only commits whose CI passed), `provision-cloud-infrastructure` (VM, Artifact Registry, WIF deployer identity, Secret Manager, Pages project, hostnames, cost-mode metadata), and transitively `bootstrap-project-skeleton` (images, health endpoint, Flyway migrations, Playwright).
- Unblocks: every later feature change ships through this pipeline; `add-observability-baseline` adds the collector to the production compose file created here.
- New files: `.github/workflows/deploy.yml`, `deploy/compose.prod.yaml`, `deploy/Caddyfile`, `deploy/scripts/{deploy.sh,render-env.sh,compat-check.sh,sync-github-config.sh}`, `web/e2e/smoke.spec.ts`, `docs/deployment.md`.
- Backend: a `migrate` run mode of the API image (runs Flyway and exits); Flyway disabled on normal startup in the cloud profile; forwarded client IP honored.
- Secrets/config in GitHub: repository variables from Terraform outputs; one secret `CLOUDFLARE_API_TOKEN` (Pages edit only) because Cloudflare has no keyless federation for GitHub Actions.
