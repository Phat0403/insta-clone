# How CI works

Workflow: [`.github/workflows/ci.yml`](../.github/workflows/ci.yml). It runs on every pull request
to `main`, on every new commit pushed to such a pull request, and on every push to `main`. It uses
no secrets or cloud credentials, so pull requests from forks behave the same.

## Jobs

The three jobs run in parallel. Their ids are the required status checks.

| Check | What it runs | Typical time |
|---|---|---|
| `backend` | `./mvnw verify` (unit tests, then integration tests against real Postgres, Valkey and MinIO containers, including the OpenAPI snapshot test), then builds the `api` and `worker` images without pushing them | ~3.5 min |
| `web` | `npm ci`, checks `src/api/schema.d.ts` matches `docs/api/openapi.json`, lint, format check, typecheck, unit tests, production build | < 1 min |
| `e2e` | Builds the images, starts api + worker + dependencies with the compose `app` profile, serves the production web build with `vite preview` and runs Playwright (Chromium) | ~3 min |

What makes a check fail:

- Any failing or erroring test. Integration tests fail instead of being skipped when containers
  cannot start, and a module whose integration tests do not run at all fails the build.
- An API change without an updated OpenAPI snapshot (`backend`), or an updated snapshot without
  regenerated web types (`web`). The README explains how to update both.
- A Dockerfile that no longer builds (`backend`).

## Reading a failure

1. Open the failed run from the pull request's checks list.
2. `backend`: the job summary lists every failing test with its message. The full Surefire and
   Failsafe reports are in the `backend-test-reports` artifact.
3. `e2e`: download the `e2e-artifacts` artifact. It contains `playwright-report/` (open
   `index.html`), `test-results/` with a screenshot and a `trace.zip` per failed test, and
   `compose-logs.txt` with the api, worker and dependency logs. Open a trace with
   `npx playwright show-trace trace.zip` or at https://trace.playwright.dev.

Artifacts are kept for 7 days and are only uploaded when a job fails.

## Cancelled runs

Pushing a new commit to a pull request cancels the run still in progress for the older commit.
Runs on `main` are never cancelled, because deployment uses them.

## Merge protection

`scripts/github/main-ruleset.json` describes the rules for `main`: changes only through pull
requests, the `backend`, `web` and `e2e` checks must pass on the latest commit, and no force
pushes or branch deletion. There are no bypass actors and no required approvals, since the owner
is the only reviewer. Apply or update it with:

```sh
scripts/github/apply-branch-ruleset.sh
```

**Not enforced yet:** the repository is private, and GitHub's Free plan enforces rulesets only on
public repositories. Run the script once the repository is public (or on GitHub Pro).

If a job id is renamed, update `required_status_checks` in the JSON and re-run the script.
Otherwise every pull request waits for a check that never reports.

### Emergency fix

If `main` must change while CI itself is broken: disable the ruleset (repository Settings → Rules →
Rulesets → main → Enforcement: Disabled), merge the fix, then set it back to Active.

## Minutes

Public repositories get unlimited GitHub-hosted runner minutes. Private repositories on the Free
plan get 2,000 minutes per month. A full run is billed about 9 minutes (each job is rounded up to
a whole minute), so roughly 200 runs fit in a month. Maven, npm and Docker layer caches keep it
there; a change to a `pom.xml` or `package-lock.json` makes the next run slower once.
