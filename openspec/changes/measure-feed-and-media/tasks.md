# Tasks

## 1. Tooling

- [ ] 1.1 Tag the commit measured by the committed baseline report as `baseline-naive` (if not already) and record the tag in `docs/benchmarks/README.md`; verify `git rev-parse baseline-naive` matches the SHA in the baseline report.
- [ ] 1.2 Add the like throughput k6 scenario (hot-post mix, toggle like/unlike, convergence probe, warm-up phase) with a smoke profile; verify the smoke profile passes against local compose with both `app.likes.buffered=false` and `true`.
- [ ] 1.3 Add `--compare <baseline-ref> <tier2-ref>` to `loadtest/run.sh` (single environment, dataset loaded once, `pg_dump` snapshot after load, restore + Valkey flush between runs, both result sets collected, teardown trap unchanged); verify a local dry run (`--target local`, smoke profile) completes both runs and produces two result folders.
- [ ] 1.4 Scrape end-of-run metrics (Valkey `used_memory`, timeline rebuild count, fan-out entries) into each run's `env.json`; verify the fields are present after the local dry run.
- [ ] 1.5 Before the comparison, run the `add-feed-load-tests` feed scenarios once against local compose with `app.feed.strategy=timeline` (small dataset), moved here from `add-fanout-timelines` task 7.1; verify k6 reports 0 failed requests and `feed.timeline.rebuild` grows only on each virtual user's first read.
- [ ] 1.6 Run the celebrity-post k6 scenario locally before and after lowering `app.feed.celebrity-threshold` below the synthetic celebrities' follower counts, moved here from `add-celebrity-pull-merge` task 6.1; verify `feed.fanout.entries` does not grow for pull authors' posts and feed reads have 0 errors.

## 2. Comparison report generator

- [ ] 2.1 Implement `loadtest/report/compare` (validate seed/size/scenario set, flag differing env fields, per-scenario tables with delta and delta %, regression marks, "Why" placeholders, `--final` refusing unfilled placeholders); verify unit tests with two fixture summaries: matching (renders), mismatched seed (fails naming the field), regression row marked.
- [ ] 2.2 Add `--readme-snippet` output that renders the README Results table from the comparison data; verify a unit test that every number in the snippet appears in the rendered comparison.
- [ ] 2.3 Document the comparison workflow (command, cost, expected duration, how to fill "Why") in `docs/benchmarks/README.md`; verify the documented command runs as written in local dry-run mode.

## 3. Measurement run

- [ ] 3.1 Run `loadtest/run.sh --compare baseline-naive <tier2-ref>` in the temporary load environment; verify both run reports are generated, the wrapper reports zero remaining `env=loadtest` resources after teardown, and the GCP billing console shows no lingering load resources.
- [ ] 3.2 Commit both run reports and raw summaries under `docs/benchmarks/` and the generated comparison report; verify the comparison lists every scenario (feed buckets, fan-out, celebrity, upload-to-visible, bytes per page, likes) and that the generator ran with `--final`.
- [ ] 3.3 Write the "Why" explanation for each scenario, marking regressions and noise (< 10%) honestly; verify `compare --final` succeeds and a self-review checklist in the PR confirms no unexplained regression.

## 4. README

- [ ] 4.1 Add the README Results section from `--readme-snippet` with machine types, dataset size, the honesty sentence and links to the comparison report and architecture docs; verify each number matches the comparison report and the text contains no claim of handling 1M DAU.

## 5. Integration check

- [ ] 5.1 Review the README, comparison report and run reports together as a reviewer would (links resolve on GitHub, numbers consistent across the three documents, environment differences flagged); verify by clicking every link in the rendered GitHub view.

## Workflow follow-up

- Archive the change after review (`openspec archive measure-feed-and-media`).
