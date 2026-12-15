# Design

## Context

- `add-observability-baseline`: api and worker export traces and metrics via OTLP to an OpenTelemetry Collector on the VM, which forwards to Grafana Cloud (free tier); logs are JSON with trace ids. Metrics come from Micrometer.
- `add-outbox-job-queue` publishes `jobs.backlog{type}`, `jobs.oldest.age.seconds{type}`, `jobs.dead{type}` (refreshed every 15 s) and success/failure counters.
- `add-fanout-timelines` serves the feed endpoint (`GET /api/v1/feed`, from `add-naive-home-feed`) and the media pipeline moves posts PROCESSING -> PUBLISHED | FAILED in the worker.
- Terraform (google + cloudflare providers, GCS remote state) is the single place for infra. One owner, so one notification target.

## Goals / Non-Goals

**Goals:**
- Few, meaningful alerts with low noise; every alert actionable via a runbook.
- Everything reproducible from code; within Grafana Cloud free-tier limits.

**Non-Goals:**
- Multi-window multi-burn-rate error-budget alerting (overkill for a single-owner demo with spiky low traffic; documented as the next step).
- Paging/on-call tools (PagerDuty, Opsgenie); email only.
- Synthetic browser monitoring; vitals come from real users only.

## Decisions

### D1. SLI sources
- Feed latency: Micrometer `http.server.requests` timer for `uri="/api/v1/feed"`, `outcome="SUCCESS"`, with `publishPercentileHistogram` enabled only for that URI and SLO boundaries added (`serviceLevelObjectives` 100, 300, 1000 ms) so p99 and "share under 300 ms" are computed from histogram buckets in Grafana (PromQL `histogram_quantile` over 5 m).
- Queue lag: `max by (type) (jobs_oldest_age_seconds)`.
- Upload-to-visible: the existing `posts.upload_to_visible` timer from `add-media-processing-pipeline` (recorded once per post by the `post.published` handler as `published_at - created_at`; creation = accepted create-post request, i.e. after the client finished uploading; client network time is excluded because it is not under our control). This change only enables its percentile histogram with a 10 s SLO boundary. FAILED posts increment a new `posts.processing.failed` counter in the FAILED branch of `post.process-media`. Alternative: start from upload-URL issuance. Rejected: mixes user network speed into a server SLO.
- Compliance over 7 days: recording expression "fraction of 5-minute windows meeting target" shown as a stat panel; no error-budget burn math in this change.
- Low traffic caveat: windows with fewer than 20 feed requests are excluded from feed SLO evaluation (otherwise one slow request on an idle demo is a breach); stated on the dashboard.

### D2. Alerting in Grafana Cloud, managed by Terraform
- Terraform `grafana` provider in a new module `infra/terraform/monitoring/` (same remote state bucket, own prefix), applying: one email contact point (owner address as a variable), notification policy (group by alertname, repeat 4 h), alert rules, dashboards from JSON files in `infra/terraform/monitoring/dashboards/`. The Grafana Cloud service-account token is a Terraform variable from the CI secret store / local env, never committed.
- Rules (all with `for` duration and `runbook_url` annotation pointing to `docs/runbooks/<alert>.md` on GitHub):
  - `FeedLatencySLO`: feed p99 (5 m) > 300 ms, `for: 10m`.
  - `QueueLagSLO`: max oldest age > 30 s, `for: 10m`.
  - `UploadToVisibleSLO`: p95 (1 h) > 10 s, `for: 10m`.
  - `ApiDown`: Grafana Cloud Synthetic Monitoring HTTP check on `https://insta-api.<domain>/actuator/health` failing, `for: 3m` (free tier includes a small number of checks).
  - `WorkerDown`: worker heartbeat metric (`app.heartbeat` gauge exported every 15 s) absent, `for: 3m` (the worker has no public endpoint).
  - `TelemetryMissing`: no API metrics received, `for: 10m` (catches a broken collector).
  - `DeadJobs`: `increase(jobs_dead[5m]) > 0`, `for: 0m`.
  - Also `LikeFlushStalled` from `add-buffered-like-counters` (`likes_flush_age_seconds > 60`, `for: 5m`).
- Alternative: Prometheus Alertmanager self-hosted on the VM. Rejected: more memory on a 4 GB VM and another thing to run; Grafana Cloud already holds the data. Alternative: clicking alerts in the UI. Rejected: not reproducible (spec: Dashboards as code).

### D3. Dashboards
- JSON dashboards (exported once from the UI, then edited in Git): `slo`, `api-red`, `feed` (timeline hit/miss, rebuilds, fan-out duration/entries, merge pull authors), `jobs`, `media`, `infra` (Valkey memory/evictions, Postgres connections, JVM heap/GC, VM CPU), `web-vitals`. Each panel title states the unit and target where applicable.

### D4. Web vitals reporting
- Web uses the `web-vitals` library (`onLCP`, `onCLS`, `onINP`); values are buffered and sent once on `visibilitychange: hidden` with `navigator.sendBeacon` to `POST /api/v1/vitals` (JSON array of `{name, value, route, navigationType, deviceClass}`), so reporting never blocks the UI. Sampling rate configurable (default 100% at demo traffic).
- `route` is the React Router route pattern (`/`, `/p/:postId`, `/:username`), never the concrete URL. `deviceClass` = mobile/desktop from viewport width. No user id is sent; the endpoint ignores the auth header and does not log IPs.
- API validates: name in {LCP, CLS, INP}; value ranges (LCP/INP 0-60,000 ms, CLS 0-10); route in an allowlist (others become `other`); max 10 entries per request; rate limit 30 requests/min per client IP using the existing Valkey rate limiter (IP used only for the limiter key, not stored in metrics). Records `web.vitals{name, route, device}` distribution summaries with histogram buckets around the thresholds (LCP 2.5 s/4 s, CLS 0.1/0.25, INP 200/500 ms). Cardinality: 3 x ~5 x 2 = 30 series.
- Alternative: Grafana Faro web SDK sending directly to Grafana Cloud. Rejected: exposes an ingest key in the SPA and adds a second telemetry path; one endpoint keeps the pipeline and privacy rules in our code.
- CORS: the endpoint allows the web origin `insta.<domain>` (same as the rest of the API).

### D5. Runbooks
- `docs/runbooks/<alert>.md` for each rule: meaning, dashboard link, how to confirm (queries/log search by trace id), first mitigations (e.g. feed: check Valkey memory/rebuild rate, switch `app.feed.strategy`; queue: check worker, dead jobs, requeue command; upload: check media job failures, libvips errors), and when to escalate (none: single owner; note the decision in the runbook).

## Risks / Trade-offs

- [Low traffic makes percentiles noisy] -> Minimum-sample rule (D1) and 10-minute `for`; documented on the dashboard.
- [Free-tier limits (series, synthetic checks)] -> Histograms only on the feed URI and vitals; series count checked in the Grafana Cloud usage page during review.
- [Alert email lost in spam] -> Test notification during setup (task) and a Gmail filter documented in the runbook README.
- [Abuse of the unauthenticated vitals endpoint] -> Validation, allowlisted labels, per-IP rate limit, bounded request size; worst case distorts a dashboard, never data.
- [Demo shut down after credit expiry fires ApiDown forever] -> Teardown runbook includes `terraform destroy` of the monitoring module or disabling the rules.

## Migration Plan

- Deploy api/worker/web with the new metrics and endpoint first, then `terraform apply` the monitoring module so rules see data from the start.
- Rollback: `terraform destroy` on the monitoring module removes alerts and dashboards; the vitals endpoint can be disabled with `app.vitals.enabled=false` and the web reporter stops sending when it receives 404.
