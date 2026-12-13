# Proposal

## Why

Tier 2 (fan-out timelines, celebrity pull-merge, buffered like counters, media processing) was built to beat the naive baseline committed by `add-feed-load-tests`. Without a like-for-like before/after comparison the CV project only claims improvements; this change produces the evidence and presents it honestly.

## What Changes

- Re-run every existing load scenario (feed read per follow bucket, fan-out throughput, celebrity post, upload-to-visible, bytes per feed page) on the Tier 2 build, in the same temporary load environment, with the same dataset seed, machine types and warm-up.
- Add a like-throughput measurement (like request latency and count convergence) so `add-buffered-like-counters` has numbers too, run on both builds.
- Produce a committed comparison report under `docs/benchmarks/` that puts baseline and Tier 2 side by side per scenario with deltas, lists every environment difference, and explains results that got worse.
- Add a "Results" section to the repository README summarizing the headline numbers with honest framing: design target from a capacity model, measured numbers on stated machines, no claim of 1M DAU.

## Capabilities

### New Capabilities

_None._

### Modified Capabilities

- `load-testing`: ADDED requirements for the before/after comparison report, comparability of runs, the like-throughput scenario, and the README results section.

## Impact

- Depends on: `add-media-processing-pipeline`, `add-fanout-timelines`, `add-celebrity-pull-merge`, `add-buffered-like-counters` (the Tier 2 behavior being measured) and `add-feed-load-tests` (scenarios, load environment, report format, naive baseline); dataset from `add-synthetic-data-generator`.
- Code: `loadtest/` (new like scenario, comparison generator), `docs/benchmarks/` (new run report, comparison report), `README.md` (Results section). No application code changes.
- Cost: two load runs in the temporary environment (~USD 2-3 each per the `add-feed-load-tests` estimate) [INFERENCE: depends on current pricing].
