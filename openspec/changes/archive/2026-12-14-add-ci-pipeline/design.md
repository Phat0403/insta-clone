# Design

## Context

After `bootstrap-project-skeleton` the repo has a Maven reactor (`./mvnw verify` runs unit tests via Surefire and `*IT` integration tests via Failsafe with Testcontainers), a web app with `lint`/`typecheck`/`test`/`build`/`gen:api` scripts, a committed OpenAPI snapshot, Dockerfiles for `api` and `worker`, and a compose `app` profile used by the Playwright suite. The repository is public on GitHub (`Phat0403/insta-clone`), so GitHub-hosted runners are free and Docker is available on `ubuntu-latest`, which Testcontainers needs.

## Goals / Non-Goals

**Goals:**
- One workflow file a junior can read top to bottom; feedback on a PR in roughly 10 minutes.
- Required checks with stable names so the branch ruleset does not need editing when jobs change internally.

**Non-Goals:**
- Publishing images, deploying or any cloud access (owned by `add-continuous-deployment`).
- Terraform checks (`provision-cloud-infrastructure` adds its own workflow).
- Dependency update bots, code coverage gates, SAST - possible later additions, not required by the plan.

## Decisions

### D1. Single workflow, three parallel jobs
`.github/workflows/ci.yml`, triggers `pull_request` (branches: main) and `push` (branches: main). Jobs: `backend`, `web`, `e2e`, all `runs-on: ubuntu-latest`, `permissions: contents: read`. `e2e` does not wait for the others (parallel is faster; it builds the images itself). Alternative: separate workflows per area with path filters - rejected; path filters make required checks "pending forever" on PRs that skip them, a classic trap.

### D2. Backend job
`actions/setup-java` (Temurin 25, Maven cache) -> `./mvnw -B verify -Drevision.sha=${GITHUB_SHA::7}`. Failsafe is configured with `failIfNoTests`-style safety and Testcontainers `disabledWithoutDocker=false` so a missing Docker fails instead of skipping. `OpenApiSnapshotIT` already enforces the contract. Then `docker buildx build` for `api` and `worker` with `push: false` and GitHub Actions layer cache (`type=gha`). Surefire/Failsafe XML reports uploaded with `actions/upload-artifact` on failure (`if: failure()`, retention 7 days) and summarized with a JUnit report action.

### D3. Web job
`actions/setup-node` (Node 24 LTS, npm cache) in `web/` -> `npm ci`, `npm run gen:api` then `git diff --exit-code src/api/schema.d.ts` (stale types fail), `lint`, `typecheck`, `test`, `build` with `VITE_APP_VERSION=${GITHUB_SHA::7}`.

### D4. E2E job
(Implementation) The images are built with `docker/build-push-action` (`load: true`, tags matching the compose `image:` names, same `gha` cache scopes as the backend job) and the stack is started with `docker compose ... up -d --no-build --wait api worker`: `--wait` on the whole profile fails because the one-shot `minio-init` exits, and `compose --build` cannot use the GitHub Actions layer cache. The Dockerfiles gained a dependency layer (only the POMs copied, Maven + dependencies resolved into the image) so a source-only change rebuilds in seconds instead of re-downloading Maven. `vite preview` runs on port 5173 because that is the origin the API's CORS allows. Original plan: `docker compose -f deploy/compose.dev.yaml --profile app up -d --build --wait`, then the web app is built and served with `vite preview` pointing at `http://localhost:8080`; `npx playwright install --with-deps chromium` (Chromium only to keep it fast; cross-browser later if needed); run Playwright with `trace: retain-on-failure`, `screenshot: only-on-failure`; upload `playwright-report/` and `test-results/` on failure; always dump `docker compose logs` on failure. Alternative: Playwright `webServer` starting everything - rejected; compose is the single definition of the stack used locally too.

### D5. Hygiene
`concurrency: group: ci-${{ github.workflow }}-${{ github.event.pull_request.number || github.sha }}`, `cancel-in-progress: ${{ github.event_name == 'pull_request' }}` (never cancel main runs - CD depends on them). `timeout-minutes`: backend 20, web 10, e2e 20. Actions pinned to full commit SHAs with a version comment.

### D6. Branch protection as code-ish
A repository ruleset for `main` (require PR, require status checks `backend`, `web`, `e2e` up to date, block force pushes and deletions; the owner can merge their own PRs since they are the only reviewer - required approvals = 0). Stored as JSON in `scripts/github/main-ruleset.json` and applied with `scripts/github/apply-branch-ruleset.sh` via `gh api`. (Implementation, owner decision) The repository stays private for now, and GitHub Free enforces rulesets only on public repositories, so the ruleset is written but not applied; task 5.1 and the "Failing checks block merging" requirement stay open until the repository is made public (or moves to GitHub Pro), at which point running the script completes them. Alternative: Terraform GitHub provider - rejected for now; adds a third provider and token handling for a one-time setting.

## Risks / Trade-offs

- [Testcontainers flakiness on shared runners (slow pulls)] -> Use pinned small images (alpine variants where available) and singleton containers; no automatic test retries, so flakiness stays visible and gets fixed.
- [Required check names drift when jobs are renamed] -> Job ids are part of the ruleset contract; documented in `docs/ci.md`.
- [GitHub Actions minutes] -> Free for public repos; if the repo becomes private, the budget is ~2,000 min/month - documented.
- [Owner bypass] -> Ruleset has no bypass actors, so even the owner goes through PRs; emergency fix path documented (temporarily disable ruleset, re-enable).
- [Private repository minutes (2,000/month on Free)] -> A full run measured about 7 runner minutes, about 9 billed minutes since each job is rounded up (backend ~3.5, e2e ~3, web ~0.5) thanks to Maven, npm and Docker layer caches; Docker build-record artifacts (90-day retention) are disabled via `DOCKER_BUILD_RECORD_UPLOAD=false`.

## Open Questions

- None.
