# Tasks

## 1. Backend run modes

- [ ] 1.1 Add the `cloud` profile (Flyway disabled on startup, forward headers, config from environment variables) and the `migrate` profile that runs Flyway and exits with a non-zero code on failure; verify `MigrateModeIT` (Testcontainers) shows exit 0 with migrations applied, a broken migration gives a non-zero exit and an unchanged schema, and the API in `cloud` profile does not migrate on startup.
- [ ] 1.2 Honor forwarded client IP from the trusted proxy; verify an IT where a request with `X-Forwarded-For: 203.0.113.7` from the trusted proxy address is seen by the API as `203.0.113.7`.

## 2. Production runtime on the VM

- [ ] 2.1 Write `deploy/compose.prod.yaml` (caddy, api, worker, valkey, postgres under `local-db`, migrate under `tools`, memory limits, health checks on the management port, `APP_IMAGE_TAG` variable); verify `docker compose -f deploy/compose.prod.yaml config` succeeds for both profiles.
- [ ] 2.2 Write `deploy/Caddyfile` (origin cert, `/api/*` and `/v3/api-docs*` proxied, everything else 404, `CF-Connecting-IP` forwarding, JSON logs); verify locally with a self-signed cert that `/api/v1/health` proxies and `/actuator/health` returns 404.
- [ ] 2.3 Write `deploy/scripts/render-env.sh` (metadata + every `runtime-env=true` labeled secret -> `/opt/insta/.env` mode 600, origin cert/key -> `/opt/insta/certs/`, `COMPOSE_PROFILES` by `db-mode`, `COMPOSE_FILE` = `compose.prod.yaml` + sorted `compose.prod.*.yaml` overlays); verify on the VM that the files are created with correct permissions and no secret is echoed to stdout.
- [ ] 2.4 Write `deploy/scripts/deploy.sh <sha>` and `--rollback` (pull, start infra services, migrate, roll out api/worker with `--wait`, local rollback on failed wait, release records, bundle and image pruning); verify by hand on the VM: deploy a known-good SHA (health UP), deploy an image whose API fails to start (previous SHA restored, exit 20), and `--rollback` swaps current/previous.

## 3. Deployment workflow

- [ ] 3.1 Write `deploy/scripts/sync-github-config.sh` (Terraform outputs -> `gh variable set --env demo`) and document creating the `demo` environment and `CLOUDFLARE_API_TOKEN`; verify `gh variable list --env demo` shows all expected variables.
- [ ] 3.2 Create `.github/workflows/deploy.yml` with `workflow_run` (CI success on push to main) and `workflow_dispatch(ref)` triggers, concurrency `deploy-demo` without cancellation, WIF auth, and the `prepare`/`images`/`web-build` jobs (build+push only if the tag is missing); verify a merge to `main` pushes `api:<sha>` and `worker:<sha>` and a dispatch of the same SHA skips the build.
- [ ] 3.3 Write `deploy/scripts/compat-check.sh <new-image> <current-image>` (throwaway Postgres container, new image `migrate`, current image boot + health within 90 s) and the `compat-check` job calling it (skip when no current release); verify locally with two images built from a scratch branch that a migration renaming a column used by the older image fails the script and an additive migration passes, then verify the job passes on a normal merge.
- [ ] 3.4 Add `deploy-backend` and `verify-backend` (IAP scp + `deploy.sh`, health/version polling for 3 minutes, `--rollback` + re-verify on failure); verify by deploying a release whose API returns `DOWN` that the previous version is restored and the run fails with outcome "rolled back".
- [ ] 3.5 Add `web/e2e/smoke.spec.ts` (`@smoke`: API operational + web version) and the `publish-web`/`verify-web` jobs (record previous Pages deployment, Wrangler deploy, smoke, Pages rollback + re-smoke on failure); verify a deliberately broken web build is rolled back to the previous Pages deployment and the run fails.
- [ ] 3.6 Add the `summary` job writing attempted version, previous version and outcome to the run summary; verify summaries for a successful run, a failed migration and a rollback.
- [ ] 3.7 Deploy the worker before the api when a release contains both (the media pipeline needs the worker's handlers before the api creates PROCESSING posts; `docs/runbooks/media-pipeline.md`), and after the first deployment of `add-media-processing-pipeline` run the media backfill on the demo; moved here from that change's integration check; verify a phone photo with GPS posted on the demo is visible within 10 s, its served variants have no metadata and `cf-cache-status`/immutable cache headers, and the backfill reports 0 unprocessed media.

## 4. Documentation

- [ ] 4.1 Write `docs/deployment.md` (pipeline diagram, first deployment, expand/contract rules with examples, compat-check limitation, manual redeploy/rollback via `workflow_dispatch`, accepted downtime, economy-mode memory settings, token rotation) and add a migration checklist item to the PR template; verify each documented command was run once.

## 5. Integration check

- [ ] 5.1 Merge a commit with an additive migration and a visible web change: CI passes, deployment runs automatically, `https://insta-api.<domain>/api/v1/health` reports the new short SHA, `https://insta.<domain>` shows the new web version with API operational, `https://insta-api.<domain>/actuator/health` returns 404, and a `workflow_dispatch` of the previous SHA restores it; repeat one deployment with the environment in economy mode.

## Workflow follow-up

- Archive the change with `openspec archive add-continuous-deployment` after review is complete.
- Verify the archived `openspec/specs/continuous-deployment/spec.md` has the Purpose and all requirements.
