# Design

## Context

- `add-feed-load-tests` provides: separate Terraform root module `infra/terraform/loadtest/`, one-command wrapper `loadtest/run.sh` (create -> load seed-42 dataset -> run scenarios -> report -> destroy), k6 scenarios (feed read per bucket 50/500/2000, fan-out throughput, celebrity, upload-to-visible, bytes per page with a 390 px DPR 3 reference viewport), 2-minute warm-up exclusion, report renderer writing `docs/benchmarks/YYYY-MM-DD-<label>.md` plus `env.json` and raw k6 summaries under `docs/benchmarks/raw/<report-name>/`, and the committed naive baseline report.
- Tier 2 changes expose switches: `app.feed.strategy`, `app.feed.celebrity-threshold`, `app.likes.buffered`; media processing has no switch.
- GCP credit expires 2027-01-02; after that a run costs real money (a few dollars).

## Goals / Non-Goals

**Goals:**
- A comparison a reviewer can trust: same env, same data, same scripts, differences listed.
- Numbers in the README traceable to committed reports.

**Non-Goals:**
- Tuning the system to improve numbers inside this change (findings become new changes).
- Measuring the live demo, the CDN, or real-user traffic (real-user web vitals belong to `add-slo-alerts`).
- CI performance gates.

## Decisions

### D1. Re-run the baseline commit in the same session instead of reusing the old baseline report
- One wrapper invocation `loadtest/run.sh --compare <baseline-ref> <tier2-ref>` creates the environment once, loads the dataset once, and runs the full suite against the baseline image, then (after `docker compose down`, Valkey flush and a Postgres restore of the freshly loaded dataset snapshot taken with `pg_dump -Fc` right after load) against the Tier 2 image. Both runs therefore share machines, dataset and scripts.
- The k6 scripts from the current commit run against both builds; the API contract is unchanged across Tier 2, so the same scripts apply. The like scenario is new, so it exists only this way for the baseline.
- The original baseline report stays committed and is linked as historical context; the comparison uses the same-session runs. If the earlier baseline differs from the re-run by more than 15% on feed p95, the report notes it (environment drift).
- Alternative: compare against the committed baseline report only. Rejected: different day/host could dominate the difference, and it lacks the like scenario. Alternative: A/B by config switches on the Tier 2 build. Rejected as the main comparison because media processing cannot be switched off and the baseline must represent the shipped Tier 1 code; it can be added later for per-change attribution.
- Baseline git ref: tag `baseline-naive` on the commit measured by the existing baseline report (created in this change if missing).

### D2. Like throughput scenario
- `constant-arrival-rate` of like/unlike toggles, 80% of requests on the 20 most-liked posts of the dataset (hot rows), default 200 req/s for 5 min after warm-up. A probe reads the hot posts every 500 ms and records the delay until the count equals the number of likes committed (tracked by the scenario). Reports p50/p95/p99 latency, error rate, max convergence delay.
- For the baseline build convergence is immediate; the report states it.

### D3. Comparison generator
- `loadtest/report/compare` reads both `env.json` files and k6 summaries, fails if dataset seed/size or scenario set differ, flags any other differing env field, and renders `docs/benchmarks/YYYY-MM-DD-comparison.md`: one table per scenario (metric, baseline, Tier 2, delta, delta %), regressions marked, a "Why" paragraph per scenario written by the owner (template placeholders must be filled before commit; the generator refuses to render if any placeholder remains on re-run with `--final`).
- Adds two derived rows that explain Tier 2: Valkey memory used after the run, and timeline rebuild count, from the worker/api metrics endpoint scraped at the end of each run.

### D4. README Results section
- Short table: feed p95/p99 at 500 and 2,000 follows, celebrity post visibility p95, upload-to-visible p95, bytes per feed page, like p99 - baseline vs Tier 2, plus one line with machines and dataset size, and the honesty sentence used in every report: "Designed for 1M DAU from a capacity model; measured on <machines> with <dataset>. This is not evidence of 1M DAU capacity." Link to the comparison report and to `docs/architecture`.
- Numbers are copied from the comparison report by the generator (`--readme-snippet` output), not typed by hand, so they stay traceable.

## Risks / Trade-offs

- [Run variance hides small effects] -> Each feed scenario runs 10 min after warm-up; report states the single-run limitation; differences under 10% are labeled "within noise" unless repeated.
- [Tier 2 is worse on some metric (e.g. celebrity read latency, Valkey memory)] -> Reported honestly as a trade-off; that is the expected cost of pull-merge and caching.
- [Dataset restore between runs takes time] -> `pg_restore` of the snapshot is faster than regeneration (~minutes); acceptable.
- [Credit expiry] -> Schedule the run before 2027-01-02 if Tier 2 is done; otherwise budget ~USD 5-6 for both runs [INFERENCE].

## Migration Plan

Docs and load-test tooling only; rollback = revert the commit.
