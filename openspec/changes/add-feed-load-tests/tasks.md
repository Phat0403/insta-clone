# Tasks

## 1. k6 project and local smoke

- [ ] 1.1 Create `loadtest/` with k6 config, shared helpers (manifest loading, login/token refresh, feed pagination, polling-until-visible, phase tags) and the `smoke`/`full` profiles; verify `k6 run --env K6_PROFILE=smoke loadtest/smoke-login.js` logs in a manifest user against local compose with a 1,000-user dataset.
- [ ] 1.2 Implement the feed read scenario (three bucket scenarios, warm-up scenario tagged `phase=warmup`, summary limited to `phase=measure`); verify the smoke run prints p50/p95/p99, rps and error rate per bucket and that warm-up requests are absent from the summary counts.
- [ ] 1.3 Implement the fan-out throughput and celebrity post scenarios (stepped post rates, follower polling probe, `not-applicable` marker when visibility equals next read); verify smoke runs produce creation latency and creation-to-visible metrics.
- [ ] 1.4 Implement the upload-to-visible scenario with committed assets in `loadtest/assets/` (licenses listed) and the bytes-per-page scenario with the reference viewport selection rule; verify smoke runs report upload-to-visible p50/p95 and median response and image bytes.
- [ ] 1.5 Write `loadtest/README.md` (scenarios, profiles, local smoke command); verify all scenarios pass the smoke profile in under 5 minutes total as documented.

## 2. Temporary load environment

- [ ] 2.1 Create the `infra/terraform/loadtest/` root module (state prefix `loadtest/`, label `env=loadtest`, `lt-` names, `n2-standard-4` app and db, `n2-standard-2` k6, pd-ssd, private IPs, IAP SSH, self-shutdown startup script); verify `terraform validate` and a `terraform plan` that shows only `lt-` resources and no changes to demo resources.
- [ ] 2.2 Add provisioning for each VM (Docker, compose files from `deploy/` without Caddy for app, Postgres + MinIO for db, k6 for runner) driven by startup scripts or SSH steps; verify one manual `apply`, health check of api over the private IP from `lt-k6`, then `destroy`.
- [ ] 2.3 Write `loadtest/run.sh` with the guard (demo URL/state refusal), apply, migrations, datagen generate+verify, scenario run, results pull, `env.json` collection, report generation and an EXIT-trap destroy plus post-destroy label check; verify a dry run with `--scenarios smoke` completes end-to-end and the label check finds no resources afterwards, and a run with a forced failure still destroys and exits non-zero.
- [ ] 2.4 Document the environment in `infra/terraform/loadtest/README.md` (machines, cost estimate, manual destroy, max-lifetime net); verify the documented manual destroy command works on a fresh apply.

## 3. Report format

- [ ] 3.1 Write `docs/benchmarks/README.md` defining the report format and the honesty statement; verify it lists every field required by the benchmark report requirement.
- [ ] 3.2 Implement the report generator from k6 JSON summaries plus `env.json` into `docs/benchmarks/YYYY-MM-DD-<label>.md` with raw summaries under `docs/benchmarks/raw/`; verify a unit test (or fixture run) renders a report from sample summaries containing every required field and a section per scenario.

## 4. Baseline run

- [ ] 4.1 Run the full suite on the naive feed (change 13 merged, default seed-42 dataset) via `loadtest/run.sh --label naive-baseline`; verify the run destroys the environment and the generated report has results for all scenarios.
- [ ] 4.2 Commit the baseline report with a short written interpretation (where latency grows with follow count, page weight with original images); verify the report links the measured git SHA and the dataset manifest seed and counts.

## 5. Integration check

- [ ] 5.1 Confirm end-to-end: smoke profile passes locally, the baseline report is in `docs/benchmarks/`, and `gcloud compute instances list --filter=labels.env=loadtest` and the disk equivalent return nothing; verify CI stays green.

## Workflow follow-up

- Archive the change after review (`openspec archive add-feed-load-tests`).
