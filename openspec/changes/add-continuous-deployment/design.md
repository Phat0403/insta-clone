# Design

## Context

Inputs from earlier changes: CI workflow `CI` with jobs `backend`/`web`/`e2e` on `main` (`add-ci-pipeline`); Artifact Registry with immutable tags, a WIF deployer identity limited to `refs/heads/main` of this repository, a Debian VM with Docker reachable only via IAP SSH, VM metadata (`db-mode`, `db-host`, `environment`, hostnames), Secret Manager secrets readable by the VM's identity, a Cloudflare Pages project and the API/web hostnames (`provision-cloud-infrastructure`); API/worker images with build version and the `/api/v1/health` endpoint, Flyway migrations in the API module, Playwright (`bootstrap-project-skeleton`). Single VM, single replica per service: zero-downtime rollout is not possible without extra machinery.

## Goals / Non-Goals

**Goals:**
- A pipeline that never leaves the demo broken for longer than one rollback cycle and never makes the database incompatible with the release that is (or was just) running.
- Everything scripted in the repo so a deploy can also be run by hand from the VM for debugging.

**Non-Goals:**
- Zero-downtime / blue-green rollout: a few seconds of 502 during container recreation is accepted for a demo (documented). Can be added later with a second api container behind Caddy.
- Reverting migrations (down migrations): never; rollback relies on expand/contract.
- Deploying the load-test environment (`add-feed-load-tests` reuses the scripts with another env name).
- OpenTelemetry Collector service and its config - added to `compose.prod.yaml` by `add-observability-baseline`.

## Decisions

### D1. Workflow shape
`.github/workflows/deploy.yml`:
- Triggers: `workflow_run` of `CI` (`types: completed`, `branches: main`), proceeding only if `conclusion == 'success'` and `event == 'push'`; `workflow_dispatch` with input `ref` (commit SHA on `main`, default: head of `main`). Running from `main` keeps the WIF `ref` condition satisfied for both triggers.
- `concurrency: { group: deploy-demo, cancel-in-progress: false }` - GitHub keeps at most one pending run and replaces it with the newest, which gives "running finishes, newest waits".
- `permissions: { id-token: write, contents: read }`; GitHub environment `demo` holds variables (from Terraform outputs via `deploy/scripts/sync-github-config.sh`) and the secret `CLOUDFLARE_API_TOKEN` (Pages edit only).
- Jobs (sequential): `prepare` -> `images` -> `web-build` -> `compat-check` -> `deploy-backend` -> `verify-backend` -> `publish-web` -> `verify-web`, with rollback steps inside the verify jobs and a final `summary` job (`if: always()`).

### D2. Versioning and artifacts
Image tag = full 40-char commit SHA; reported version = 7-char short SHA (matches `/api/v1/health`). `images` checks whether `api:<sha>` and `worker:<sha>` already exist (manual redeploy) and builds/pushes only if missing - rebuilt from the same commit, so content is equivalent. Immutable tags in the registry prevent overwrites. `web-build` runs `npm ci && npm run build` with `VITE_APP_VERSION=<short sha>` and `VITE_API_BASE_URL=https://insta-api.<domain>`, uploaded as a workflow artifact.

### D3. Migrations as a separate step
The API image gains a `migrate` mode: `SPRING_PROFILES_ACTIVE=cloud,migrate` runs Flyway against the configured database with `web-application-type=none` and exits 0/non-zero. In profile `cloud`, `spring.flyway.enabled=false`, so the API never migrates on startup and an older image never trips over newer migrations it does not know (Flyway is not running in it). `compose.prod.yaml` defines `migrate` as a service under profile `tools` so it never starts with `up`. Postgres DDL is transactional, so a failing migration leaves the schema unchanged. Alternative: separate `flyway/flyway` image with copied SQL - rejected; two artifacts to keep in sync and Java-based migrations would be impossible.

### D4. Expand/contract and the N-1 compatibility check
Rules (documented in `docs/deployment.md`): only additive changes in a release (new tables, nullable columns or columns with defaults, new indexes `CONCURRENTLY` in their own migration); renames/drops/type changes happen as expand (add new + dual write) -> migrate data -> contract (drop old) across at least two releases; API changes are additive too because browsers may still run the previous web build. `compat-check` enforces the schema part on the runner via `deploy/scripts/compat-check.sh <new-image> <current-image>` (also runnable on a laptop): start a throwaway Postgres container (same major), run the NEW image in `migrate` mode, then start the CURRENT image (SHA read from `/opt/insta/release/current` on the VM via IAP SSH) with `ddl-auto=validate` against it and require `/actuator/health/readiness` UP and `/api/v1/health` 200 within 90 s. First deploy (no current release) skips the check. Limitation (documented): a boot check catches missing/renamed tables and columns, not semantic incompatibilities such as a new NOT NULL column without default breaking old inserts - those are covered by the written rules and review.

### D5. Rollout on the VM
`deploy-backend` copies `deploy/` at the commit to `/opt/insta/<sha>/` with `gcloud compute scp --tunnel-through-iap` and runs `sudo /opt/insta/<sha>/scripts/deploy.sh <sha>`:
1. `render-env.sh`: read VM metadata and Secret Manager (VM identity) into `/opt/insta/.env` (mode 600) and `/opt/insta/certs/` (origin cert/key); every environment secret labeled `runtime-env=true` is written as an upper-snake-case variable without the `<env>-` prefix (e.g. `demo-db-password` -> `DB_PASSWORD`), so later changes add runtime secrets by Terraform alone (Terraform lists their ids in the VM metadata key `runtime-secrets`, because the VM identity may read these secrets but not list the project's secrets); `COMPOSE_PROFILES=local-db` when `db-mode=local`, DB host from `db-host` or `postgres`; `COMPOSE_FILE` = `compose.prod.yaml` plus every overlay `compose.prod.*.yaml` present in the bundle (sorted), so other changes can add services (e.g. the OTel Collector from `add-observability-baseline`) without editing the deploy scripts.
2. `docker compose pull`, then `up -d --wait caddy valkey [postgres]`.
3. `docker compose run --rm migrate` with `APP_IMAGE_TAG=<sha>`; non-zero -> exit with code 10 (nothing rolled out).
4. `APP_IMAGE_TAG=<sha> docker compose up -d --wait api worker` (container health checks hit the management port); failure -> immediately re-up the previous SHA and exit 20.
5. Write `/opt/insta/release/previous` <- old current, `/opt/insta/release/current` <- `<sha>`; keep the last 5 `/opt/insta/<sha>/` bundles.
`deploy.sh --rollback` re-ups the `previous` SHA (no migrations) and swaps the records. Alternative: pull-based agent on the VM - rejected; more moving parts, and push via IAP keeps no open ports.

### D6. Production compose and edge
`deploy/compose.prod.yaml`: `caddy` (80/443), `api` (8080 internal, management 8081 not published), `worker`, `valkey` (no persistence, `maxmemory 256mb`, `allkeys-lru`; later changes may tune), `postgres` (profile `local-db`, named volume), `migrate` (profile `tools`). Memory limits sized for `e2-medium` (api ~1.2 GB, worker ~768 MB, valkey ~320 MB, caddy ~64 MB) with `-XX:MaxRAMPercentage=75`; documented smaller values for economy `e2-small`. Caddyfile: one site block for the API hostname with `tls /certs/origin.pem /certs/origin.key`, `reverse_proxy api:8080` only for `/api/*` and `/v3/api-docs*`, everything else 404 (so `/actuator` is unreachable), sets `X-Forwarded-For` from `CF-Connecting-IP` (trustworthy because the firewall admits only Cloudflare), JSON access logs. Spring: `server.forward-headers-strategy=native` with Caddy as the only trusted proxy.

### D7. Verification and rollback
- `verify-backend`: poll `https://insta-api.<domain>/api/v1/health` for up to 3 minutes until HTTP 200, `status=UP`, `version=<short sha>`. On failure: `deploy.sh --rollback` via IAP, re-verify that the previous version is `UP`, mark job failed (outcome "rolled back"; if re-verify fails too, outcome "rollback failed" and the summary says manual action is needed).
- `publish-web`: before publishing, record the current production Pages deployment id; `wrangler pages deploy dist --project-name <project> --branch main --commit-hash <sha>`.
- `verify-web`: Playwright `web/e2e/smoke.spec.ts` (tag `@smoke`, Chromium) against `https://insta.<domain>`: page shows API operational and web version `<short sha>`, retried for up to 3 minutes for propagation. On failure: Cloudflare Pages rollback API to the recorded deployment id, re-run the smoke test expecting the previous version, mark failed. API stays on the new version (backward compatible by D4).
- `summary`: writes attempted version, previous version, and outcome to `$GITHUB_STEP_SUMMARY`.

### D8. First deployment
`docs/deployment.md` describes the bootstrap: run `sync-github-config.sh` after `terraform apply`, create the `demo` GitHub environment and Cloudflare token, then trigger `workflow_dispatch`; the compat check is skipped because no release exists.

## Risks / Trade-offs

- [Seconds of downtime during container recreation] -> Accepted and documented; smoke test window tolerates it.
- [Boot-only compatibility check misses semantic incompatibilities] -> Written expand/contract rules, PR checklist item, and migrations reviewed in PRs.
- [Manual rollback to a release older than a contract migration fails] -> Its health check fails and the automatic rollback restores the previous release; documented as "only roll back to releases after the last contract migration".
- [Long-lived Cloudflare token in GitHub] -> Scoped to Pages edit on one account, stored in the `demo` environment, rotation documented.
- [IAP SSH flakiness from runners] -> `gcloud compute ssh` retried up to 3 times; scripts are idempotent.
- [Disk fills with old images] -> `docker image prune` of images not used by current/previous release at the end of `deploy.sh`.

## Migration Plan

First deploy per D8. Rollback of this change itself: disable the workflow; the VM keeps running the last release.

## Open Questions

- None.
