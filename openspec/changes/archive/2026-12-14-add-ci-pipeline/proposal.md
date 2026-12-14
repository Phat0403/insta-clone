# Proposal

## Why

Without automated checks, every merge to `main` can silently break the build, the tests or the API contract, and continuous deployment (change 4) would ship that breakage straight to the live demo. A CI pipeline on GitHub Actions that runs the real test suites (including Testcontainers integration tests and Playwright E2E) on every pull request is the gate everything later relies on, and is itself CV evidence of a professional workflow.

## What Changes

- Add a GitHub Actions CI workflow that runs on every pull request targeting `main` and every push to `main`.
- Backend job: build and run unit + integration tests (Testcontainers with real Postgres, Valkey, MinIO), verify the OpenAPI snapshot, and build the `api` and `worker` container images without pushing.
- Web job: install, lint, typecheck, unit tests, production build, and check the generated API types are up to date with the OpenAPI snapshot.
- E2E job: start the full local stack and run the Playwright suite.
- Pipeline hygiene: dependency caching, cancellation of superseded runs, job timeouts, test reports and Playwright traces uploaded on failure, no secrets needed.
- A documented, scripted branch-protection ruleset on `main` that requires the CI checks to pass and requires pull requests.
- A CI status badge and a "How CI works" section in the docs.

## Capabilities

### New Capabilities

- `ci-pipeline`: Automated verification of every proposed and merged change - which checks run, when they run, what blocks a merge, and what evidence a failed run leaves behind.

### Modified Capabilities

(none)

## Impact

- Dependencies on earlier changes: `bootstrap-project-skeleton` (Maven build, web scripts, OpenAPI snapshot, Dockerfiles, compose `app` profile, Playwright suite).
- Unblocks: `add-continuous-deployment` (deploys only commits that passed CI).
- New files: `.github/workflows/ci.yml`, `scripts/github/apply-branch-ruleset.sh` (+ ruleset JSON), `docs/ci.md`, README badge.
- External systems: GitHub Actions (free minutes for public repositories), GitHub repository rulesets. No cloud credentials are used by CI.
