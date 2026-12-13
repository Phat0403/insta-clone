# Tasks

## 1. Workflow skeleton

- [x] 1.1 Create `.github/workflows/ci.yml` with `pull_request` (main) and `push` (main) triggers, `permissions: contents: read`, the concurrency group (cancel only for PRs), and three placeholder jobs `backend`, `web`, `e2e` with timeouts and SHA-pinned actions; verify a test PR shows three green checks.

## 2. Backend job

- [x] 2.1 Implement the `backend` job: Temurin 25 with Maven cache, `./mvnw -B verify -Drevision.sha=<short sha>`; verify the run log shows Failsafe `*IT` tests executed (non-zero count) and a second run restores the Maven cache.
- [x] 2.2 Ensure integration tests fail instead of skip when Docker is missing (Testcontainers config + Failsafe settings); verify locally by running `./mvnw verify` with Docker stopped and observing a failure, not a skip.
- [x] 2.3 Add Docker Buildx builds of the `api` and `worker` images with `push: false` and `gha` cache; verify by temporarily breaking a Dockerfile on a test PR and seeing the `backend` check fail.
- [x] 2.4 Upload Surefire/Failsafe reports on failure (retention 7 days) and publish a test summary; verify with a deliberately failing test on a test PR that the artifact downloads and the summary names the test.

## 3. Web job

- [x] 3.1 Implement the `web` job: Node 24 with npm cache, `npm ci`, `gen:api` + `git diff --exit-code`, `lint`, `typecheck`, `test`, `build` with `VITE_APP_VERSION`; verify on test PRs that a type error and a stale `schema.d.ts` each fail the check.

## 4. E2E job

- [x] 4.1 Implement the `e2e` job: compose `app` profile `up --build --wait`, build + `vite preview` the web app against the local API, install Chromium, run Playwright; verify the status-page E2E passes in CI.
- [x] 4.2 Configure Playwright traces/screenshots on failure and upload `playwright-report/`, `test-results/` and `docker compose logs` on failure; verify with a deliberately failing E2E assertion on a test PR that the trace opens in the Playwright trace viewer.

## 5. Merge protection and docs

- [ ] 5.1 Write `scripts/github/main-ruleset.json` (require PR, required checks `backend`/`web`/`e2e`, block force push and deletion) and `scripts/github/apply-branch-ruleset.sh` using `gh api`; verify after applying that a direct `git push` to `main` is rejected and a PR with a failing check shows "Merging is blocked".
- [x] 5.2 Write `docs/ci.md` (what runs, how to read failures and download artifacts, required check names, fork behavior, emergency procedure) and add the CI badge to `README.md`; verify links render on GitHub and the badge shows the main status.

## 6. Integration check

- [x] 6.1 Open a clean PR with a trivial change and confirm all three checks pass without any repository secrets configured, a superseding push cancels the older run, and merging lands on `main` and triggers a `push` run that passes.

## Workflow follow-up

- Archive the change with `openspec archive add-ci-pipeline` after review is complete.
- Verify the archived `openspec/specs/ci-pipeline/spec.md` has the Purpose and all requirements.
