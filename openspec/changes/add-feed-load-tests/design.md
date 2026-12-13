# Design

## Context

See proposal.md - Why. The live demo is one shared-core `e2-medium` VM plus shared-core Cloud SQL; measuring there would be noisy, would hurt the demo and would measure burst credits rather than the code. `provision-cloud-infrastructure` already set up the GCP project, Artifact Registry and a GCS bucket for Terraform remote state. CI builds api/worker images to Artifact Registry. The synthetic generator (change 15) produces the dataset and a manifest of bucket users and celebrities.

## Goals / Non-Goals

**Goals:**
- Same scenarios, same dataset, same machines for baseline (now) and after Tier 2 (change 22).
- One command per run; teardown guaranteed; cost of a run in single-digit dollars.
- Reports that state exactly what was measured.

**Non-Goals:**
- Pass/fail performance gates in CI (load runs are manual).
- Measuring the CDN or Cloudflare (the load env has no CDN; images come straight from object storage).
- Before/after comparison report (owned by `measure-feed-and-media`).

## Decisions

### D1. Separate Terraform stack, not a workspace of the demo stack
`infra/terraform/loadtest/` is its own root module with its own state prefix (`loadtest/`) in the existing GCS state bucket. It reuses the project and Artifact Registry by data source only (read, never managed). All resources get label `env=loadtest` and name prefix `lt-`.
- Alternative: `terraform workspace` of the demo stack. Rejected: one wrong `workspace select` could plan against the demo; a separate root module cannot touch demo resources at all.

### D2. Machines (asia-southeast1, same zone)
- `lt-app`: `n2-standard-4` (4 dedicated vCPU, 16 GB) running api, worker and Valkey via the same compose file as the demo (`deploy/`), without Caddy/TLS (plain HTTP inside the VPC).
- `lt-db`: `n2-standard-4` with a 100 GB `pd-ssd` running Postgres in a container, same major version as production Cloud SQL, settings recorded in the report; MinIO also runs here as object storage.
- `lt-k6`: `n2-standard-2` running k6, so the load generator never competes with the app for CPU.
- Private IPs only plus IAP SSH for the operator; no public endpoints.
- Alternatives: Cloud SQL with dedicated cores (more expensive, slower to create/destroy, ~10 min); running k6 from the laptop (measures home internet). Rejected for cost and noise. The report states that the DB is self-managed Postgres, not Cloud SQL.
- Cost estimate [INFERENCE, check current pricing before the run]: ~USD 0.5-0.7/hour for the three VMs plus disk; a 3-4 hour run ~USD 2-3.

### D3. Run wrapper `loadtest/run.sh`
Steps: guard -> `terraform apply` -> wait for SSH/health -> start compose on `lt-app` with the image tag of the commit under test -> run Flyway migrations -> run `datagen generate --seed 42` (default size) on `lt-db` and `verify` -> copy manifest to `lt-k6` -> run scenarios -> pull results (k6 JSON summaries, JVM/DB info) -> generate report -> `terraform destroy`.
- `trap ... EXIT` runs `terraform destroy -auto-approve` on any exit; after destroy it lists resources with label `env=loadtest` (`gcloud compute instances/disks list --filter`) and fails loudly if any remain.
- Guard: refuses if the target base URL matches the demo domain, if the Terraform state prefix is not `loadtest/`, or if the working directory is not `infra/terraform/loadtest`.
- Safety net for a crashed laptop: every VM gets a startup-script self-shutdown after a max lifetime (default 6 h); disks remain billable, so the doc includes the manual `terraform destroy` command.

### D4. k6 scenarios
- Login once per virtual user in `setup()` using manifest users and the synthetic password; tokens refreshed if a run exceeds 15 min.
- Feed read: `constant-arrival-rate` executor per bucket (separate scenarios tagged `bucket=50|500|2000`), default 50 req/s per bucket for 10 min, each iteration reads page 1 and follows the cursor up to 3 pages.
- Fan-out: regular users create text+media posts (pool images already in storage, media rows created via the normal upload flow) at a fixed rate stepped up (2, 5, 10, 20 posts/s); a probe logs in as one follower per post and polls the feed every 250 ms up to 30 s. Throughput = highest step where p95 visibility stays < 10 s with < 1% errors. For the naive feed this is reported as "no fan-out step; visibility equals next read".
- Celebrity: top celebrity posts once per minute for 10 min; 200 sampled followers poll as above; their feed latency recorded under tag `phase=celebrity`.
- Upload-to-visible: request upload URL -> PUT a 2-3 MB JPEG from `loadtest/assets/` -> create post -> poll a follower's feed; timeout 60 s.
- Bytes per page: reference viewport 390 CSS px at DPR 3 (a common phone), image URL choice mirrors the web client (largest srcset candidate needed; for Tier 1 the original). Fetches every image on page 1 for 200 users and sums `Content-Length`.
- Warm-up: each measured scenario is preceded by a scenario of the same shape tagged `phase=warmup` (default 2 min); summaries and thresholds use only `phase=measure` sub-metrics.
- Smoke profile: `K6_PROFILE=smoke` shrinks rates/durations (seconds, 1-2 req/s) and points at `http://localhost:8080`.

### D5. Report format
- `docs/benchmarks/README.md` defines the format; `loadtest/report/` has a small Node/TS or k6 `handleSummary` script that renders `docs/benchmarks/YYYY-MM-DD-<label>.md` from the k6 JSON summaries plus an `env.json` collected by the wrapper (`java -version`, `-XX:+PrintFlagsFinal` heap/GC lines or `jcmd VM.flags`, container memory limit, `SELECT version()` and key Postgres settings, machine types from Terraform output, git SHA, k6 version, dataset manifest seed/counts).
- Raw k6 JSON summaries stored alongside under `docs/benchmarks/raw/<report-name>/` (small; full per-request output not committed).
- Every report ends with the honesty line: "Designed for 1M DAU from a capacity model; measured on <machines>. This is not evidence of 1M DAU capacity."

### D6. JVM settings recorded, not tuned
The api/worker run with the same JVM flags as the demo, except heap sized for the larger machine (`-XX:MaxRAMPercentage=50` in the load env). GC is left at the JVM default (G1) and recorded; tuning is out of scope so baseline and after-runs stay comparable.

## Risks / Trade-offs

- [Forgotten environment keeps billing] -> EXIT trap destroy, post-destroy label check, VM self-shutdown, budget alert from change 3.
- [Credit expires 2027-01-02] -> run the baseline as soon as change 13 and 15 are done; after expiry a run still costs only a few dollars.
- [Self-managed Postgres differs from Cloud SQL] -> stated in every report; the comparison is baseline vs Tier 2 on the same env, not env vs demo.
- [Dataset load (~30 min) dominates run time] -> acceptable per run; optional later optimization: keep a pg_dump of the seed-42 dataset in GCS (not in this change).
- [k6 runner becomes the bottleneck] -> report k6 VM CPU; the runner is a separate VM and can be scaled up via a Terraform variable.
- [Pool images are already small, so upload scenario uses dedicated 2-3 MB assets] -> committed under `loadtest/assets/` (owner photos/CC0, < 15 MB total).

## Migration Plan

Additive. Rollback = delete `loadtest/` and the stack; the stack has no state while no run is active.
