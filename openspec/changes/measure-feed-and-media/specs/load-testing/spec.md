# Spec Delta

## ADDED Requirements

### Requirement: Before/after comparison report
The repository SHALL contain a comparison report under `docs/benchmarks/` that presents, for every load scenario, the naive baseline and the Tier 2 results side by side with absolute and percentage differences, and links both underlying run reports.

#### Scenario: Every scenario compared
- **WHEN** a reviewer opens the comparison report
- **THEN** it contains feed read p50/p95/p99 for each follow bucket, fan-out throughput, celebrity post cost, upload-to-visible p50/p95, bytes per feed page, and like throughput, each with baseline value, Tier 2 value and difference

#### Scenario: Regressions explained
- **WHEN** a Tier 2 result is worse than its baseline value
- **THEN** the report marks it as a regression and gives an explanation or states that the cause is unknown

### Requirement: Comparable runs
The baseline and Tier 2 runs used in the comparison SHALL use the same scenarios, dataset seed and size, machine types, JVM and database settings, and warm-up duration; any difference SHALL be listed in the comparison report.

#### Scenario: Matching environment
- **WHEN** the comparison report is generated from two run reports
- **THEN** it lists the environment fields of both runs and flags every field whose value differs

#### Scenario: Mismatched dataset rejected
- **WHEN** the comparison is generated from two run reports with different dataset seeds or sizes
- **THEN** generation fails with an error naming the mismatched field

### Requirement: Like throughput scenario
The load suite SHALL measure like and unlike requests at a fixed rate, concentrated on a small set of popular posts, reporting request latency percentiles, error rate, and the time until the displayed like count equals the number of likes.

#### Scenario: Like results reported
- **WHEN** the like scenario completes
- **THEN** the results contain p50, p95, p99 like latency, error rate, and the maximum observed delay until counts converged

### Requirement: README results section
The repository README SHALL contain a Results section that summarizes the headline before/after numbers, names the machines they were measured on, links the comparison report, and states that the 1M DAU figure is a design target from a capacity model, not a measured capacity.

#### Scenario: Honest framing present
- **WHEN** a reader opens the README Results section
- **THEN** it shows measured numbers with their machine types and dataset size, links the comparison report, and contains no claim that the system handles 1M DAU

#### Scenario: Numbers traceable
- **WHEN** a reader follows any number in the README Results section
- **THEN** the same number appears in the linked comparison report
