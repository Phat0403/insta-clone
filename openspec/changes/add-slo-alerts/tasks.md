# Tasks

## 1. SLI metrics

- [ ] 1.1 Enable percentile histograms with SLO boundaries (100/300/1000 ms) for the feed URI only; verify a Spring Boot test that `/actuator/prometheus` (or the OTLP test exporter) shows the feed histogram buckets and no histogram buckets for other URIs.
- [ ] 1.2 Enable a percentile histogram with a 10 s boundary on the existing `posts.upload_to_visible` timer and add `posts.processing.failed` in the FAILED branch of `post.process-media`; verify a worker integration test that a post published after a controlled delay records one sample of about that delay and a failed post records none in the histogram.
- [ ] 1.3 Export the worker `app.heartbeat` gauge every 15 s; verify a unit test with a fake clock and the gauge visible in the worker metrics after start.

## 2. Web vitals

- [ ] 2.1 Add `POST /api/v1/vitals` (no auth, validation, route allowlist, max 10 entries, 30 req/min per IP rate limit, `app.vitals.enabled`) recording `web.vitals{name,route,device}`; verify integration tests: valid report recorded, unknown metric or negative value -> 400 with nothing recorded, 31st request in a minute -> 429, and no user id/IP in metric tags.
- [ ] 2.2 Regenerate OpenAPI types and add the web reporter (`web-vitals` LCP/CLS/INP, route pattern from React Router, device class, buffered `sendBeacon` on page hide, stop on 404); verify Vitest tests with mocked `web-vitals` callbacks and `sendBeacon` asserting payload shape and no identifiers in it.
- [ ] 2.3 Add a Playwright E2E: load the feed page, navigate away/close the page, and assert a `POST /api/v1/vitals` request with LCP and CLS entries for route `/` was sent and accepted (204); verify it passes against the local compose stack.

## 3. Monitoring as code

- [ ] 3.1 Create `infra/terraform/monitoring/` with the `grafana` provider, remote state prefix, token and owner email variables, and the email contact point + notification policy; verify `terraform plan` shows only additions and `terraform apply` creates the contact point, then send a test notification and confirm it arrives in the inbox.
- [ ] 3.2 Add alert rules `FeedLatencySLO`, `QueueLagSLO`, `UploadToVisibleSLO`, `WorkerDown`, `TelemetryMissing`, `DeadJobs`, `LikeFlushStalled` with `for` durations and `runbook_url`; verify `terraform apply` succeeds and each rule evaluates (state Normal) in the Grafana alerting UI.
- [ ] 3.3 Add the synthetic HTTP check for the API health endpoint and the `ApiDown` rule; verify by stopping the api container on the demo VM for 4 minutes and receiving the email, then the resolved email after restart.
- [ ] 3.4 Add dashboards `slo`, `api-red`, `feed`, `jobs`, `media`, `infra`, `web-vitals` as JSON applied by Terraform (low-traffic sample rule shown on the SLO dashboard); verify deleting one dashboard in the UI and re-running `terraform apply` recreates it identically.

## 4. Runbooks and docs

- [ ] 4.1 Write `docs/runbooks/<alert>.md` for every rule (meaning, confirm, mitigate, links) plus `docs/runbooks/README.md` with the SLO table and email-filter tip; verify every `runbook_url` in Terraform resolves to an existing file (small script or CI check).
- [ ] 4.2 Document SLO definitions, windows and the low-traffic rule in `docs/architecture` (observability section) and add a short "Monitoring" paragraph with a dashboard screenshot to the README; verify links render on GitHub.

## 5. Alert drills

- [ ] 5.1 Drill `DeadJobs`: enqueue a job type whose handler always fails in the demo (or local stack pointed at Grafana Cloud) and verify the alert email names the job type; requeue/clean up afterwards.
- [ ] 5.2 Drill `QueueLagSLO`: stop the worker for 12 minutes while creating posts and verify the alert fires, then recovers with a resolved email after restart; verify a 3-minute stop produces no alert.

## 6. Integration check

- [ ] 6.1 After a normal day of demo use, review the SLO dashboard (all three SLOs computed, web vitals p75 per route populated, no alert noise beyond drills); verify by recording the screenshot and observations in the PR description.

## Workflow follow-up

- Archive the change after review (`openspec archive add-slo-alerts`).
