# Proposal

## Why

Tier 2 (hybrid fan-out, media pipeline, buffered likes) is only worth building if we can show what it improves. We need repeatable k6 scenarios, an isolated environment that does not share CPU with anything else, and a committed baseline report of the naive feed (change 13) taken BEFORE any Tier 2 work lands, so the later before/after comparison (change 22) is honest.

## What Changes

- `loadtest/` k6 project with the scenarios from the plan: feed read latency (p50/p95/p99) for users with ~50 / ~500 / ~2000 follows, fan-out throughput, celebrity post cost, upload-to-visible latency, and bytes per feed page. Each scenario has an excluded warm-up phase and a local smoke profile.
- A separate, temporary Terraform stack `infra/terraform/loadtest/` (own state prefix, never the live demo's) with dedicated-CPU machines for app, database and the k6 runner, created and destroyed per run by one wrapper script, with teardown guaranteed on failure.
- A report format and template under `docs/benchmarks/`, recording machine types, JVM version, heap, GC, dataset (seed, size), git commit, k6 version, warm-up exclusion and results.
- The first committed report: baseline run of the naive feed on the synthetic default dataset.

## Capabilities

### New Capabilities
- `load-testing`: k6 scenarios, the temporary isolated load environment and its lifecycle, the benchmark report format, and the committed baseline.

### Modified Capabilities
- None.

## Impact

- Code/infra: new `loadtest/` (k6 scripts, helpers, run wrapper), new `infra/terraform/loadtest/` stack, new `docs/benchmarks/` report template and baseline report. No production code changes; the api/worker images are reused as built by CI.
- Cost: a few dollars of GCP credit per run (temporary dedicated-CPU VMs for a few hours); the stack is destroyed after each run. The GCP credit expires 2027-01-02, so the baseline should run before then.
- Depends on earlier changes: `add-naive-home-feed` (system under test), `add-synthetic-data-generator` (dataset and manifest), `provision-cloud-infrastructure` (GCP project, Artifact Registry, Terraform remote state bucket and conventions).
- Consumed by: `add-fanout-timelines`, `add-buffered-like-counters` (need the baseline first) and `measure-feed-and-media` (re-runs the same scenarios).
