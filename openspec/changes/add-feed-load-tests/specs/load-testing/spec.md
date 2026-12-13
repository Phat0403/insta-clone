# Spec Delta

## Purpose

Measure feed and media performance repeatably in an isolated, temporary environment and publish the results as committed reports, so architecture changes are judged by before/after numbers rather than claims.

## ADDED Requirements

### Requirement: Feed read latency scenario
The load suite SHALL measure home feed page reads at a fixed request rate for synthetic users with ~50, ~500 and ~2000 follows, and SHALL report p50, p95, p99 latency, throughput and error rate separately for each follow bucket.

#### Scenario: Per-bucket percentiles
- **WHEN** the feed read scenario completes
- **THEN** the results contain p50, p95, p99, requests per second and error rate for each of the three follow buckets

#### Scenario: Paginated reads
- **WHEN** a virtual user reads its feed
- **THEN** it requests the first page and follows the returned cursor for further pages, and every page response is counted in the results

### Requirement: Fan-out throughput scenario
The load suite SHALL measure how many new posts per second the system can make visible to followers, reporting post-creation latency and the time from creation until the post appears in a sampled follower's feed. Where the system under test has no fan-out step, the report SHALL state that explicitly.

#### Scenario: Visibility delay reported
- **WHEN** the fan-out scenario creates posts by regular users at a fixed rate
- **THEN** the results contain creation latency percentiles and creation-to-visible-in-follower-feed percentiles

### Requirement: Celebrity post scenario
The load suite SHALL measure the cost of a post by a celebrity account (the largest follower count in the dataset): its creation latency, the time until it is visible to sampled followers, and the feed read latency of those followers while it is distributed.

#### Scenario: Celebrity post measured
- **WHEN** the celebrity scenario creates a post as the top celebrity from the manifest
- **THEN** the results contain its creation latency, creation-to-visible percentiles across sampled followers, and follower feed read percentiles during the run

### Requirement: Upload-to-visible scenario
The load suite SHALL measure the full upload path: requesting an upload URL, uploading an image, creating a post, and polling until the post is visible to a follower, reporting p50 and p95 of the total time.

#### Scenario: Upload path timed
- **WHEN** the upload-to-visible scenario completes
- **THEN** the results contain p50 and p95 of upload-to-visible time and the count of uploads that never became visible within the timeout

### Requirement: Bytes per feed page scenario
The load suite SHALL measure the bytes a client transfers to show one feed page: the feed response size and the total size of the images the web client would load for a documented reference viewport.

#### Scenario: Page weight reported
- **WHEN** the bytes-per-page scenario completes
- **THEN** the results contain the median feed response bytes and median image bytes per page for the reference viewport

### Requirement: Warm-up exclusion
Every measured scenario SHALL start with a warm-up phase of configurable duration (default 2 minutes) whose samples are excluded from the reported results, and the report SHALL state the warm-up duration.

#### Scenario: Warm-up samples excluded
- **WHEN** a scenario runs with a 2 minute warm-up
- **THEN** reported percentiles and counts include only requests started after the warm-up ended

### Requirement: Local smoke profile
Every scenario SHALL be runnable with a short smoke profile against the local docker compose stack with a small synthetic dataset, so scripts can be checked without cloud cost.

#### Scenario: Smoke run passes locally
- **WHEN** the smoke profile runs against local compose loaded with a 1,000-user synthetic dataset
- **THEN** every scenario completes within 5 minutes in total with no script errors

### Requirement: Isolated temporary load environment
Load tests SHALL run only in a temporary environment that is separate from the live demo (separate infrastructure state, no shared machines, databases, caches or buckets) and uses dedicated-CPU machine types, never shared-core ones. The tooling SHALL refuse to target the live demo.

#### Scenario: Demo target refused
- **WHEN** the run tooling is pointed at the live demo's base URL or infrastructure state
- **THEN** it exits with an error before sending any load

#### Scenario: Separate resources
- **WHEN** the load environment is created
- **THEN** none of its machines, databases, caches or buckets is shared with the live demo and every machine uses a dedicated-CPU type

### Requirement: Environment lifecycle per run
A single command SHALL create the load environment, load the synthetic dataset, run the scenarios, collect the results, and destroy the environment. Destruction SHALL happen even when an earlier step fails and SHALL leave no billable load-environment resources.

#### Scenario: Teardown after success
- **WHEN** a load run completes successfully
- **THEN** results are saved locally and the environment is destroyed, and listing resources labeled for the load environment returns none

#### Scenario: Teardown after failure
- **WHEN** a step of a load run fails
- **THEN** the environment is still destroyed and the command exits with a non-zero status

### Requirement: Benchmark report format
Each load run SHALL produce a report under `docs/benchmarks/` recording date, git commit, machine types (vCPU, memory), JVM version, heap settings, GC, database version and settings, dataset seed and size, k6 version, warm-up duration and per-scenario results, plus a statement that numbers are measured on that environment and not a claim of 1M DAU capacity.

#### Scenario: Report completeness
- **WHEN** a load run finishes
- **THEN** a report is generated that contains every listed field and a results section per scenario

### Requirement: Naive feed baseline
The repository SHALL contain a baseline report of the naive fan-out-on-read feed measured with all scenarios on the default synthetic dataset before any Tier 2 feed change is merged.

#### Scenario: Baseline committed
- **WHEN** a reviewer opens `docs/benchmarks/`
- **THEN** a baseline report for the naive feed exists with results for all scenarios and the commit it measured
