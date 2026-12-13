# Proposal

## Why

The observability baseline ships traces, metrics and logs, but nobody is told when the demo is slow or broken, and there is no stated target to judge Tier 2 against in production. Defining SLOs for the three user-visible promises (fast feed, timely background work, fast upload-to-visible), alerting on them, and reporting real-user Core Web Vitals completes the "monitoring" part of the full lifecycle this project demonstrates.

## What Changes

- Define three SLOs with explicit measurement windows: home feed p99 latency < 300 ms, job queue lag < 30 s, upload-to-visible p95 < 10 s.
- Publish the existing upload-to-visible timer (post creation accepted -> post PUBLISHED) as a histogram with a 10 s boundary, and count failed processing separately.
- Alert rules that notify the owner by email when an SLO is breached for a sustained period, when the service is down, and when jobs go dead; each alert links a runbook.
- Dashboards (as code) for SLO status, API RED metrics, feed internals, job queue, media pipeline, Valkey/Postgres health and web vitals.
- The web app reports Core Web Vitals (LCP, CLS, plus INP) from real users to the API, which records them as metrics with low-cardinality labels; dashboards show p75 against Google's "good" thresholds.
- Alert rules, contact point and dashboards are managed by Terraform (Grafana provider) next to the existing infrastructure.

## Capabilities

### New Capabilities

_None._

### Modified Capabilities

- `observability`: ADDED requirements for the three SLOs, SLO alerting, availability and dead-job alerts, runbooks, dashboards as code, and real-user Core Web Vitals reporting.

## Impact

- Depends on: `add-observability-baseline` (OTel Collector, Grafana Cloud, Micrometer, JSON logs), `add-outbox-job-queue` (queue backlog/lag/dead metrics), `add-fanout-timelines` (feed read path and fan-out metrics). Also uses `provision-cloud-infrastructure` (Terraform root and state) and the media pipeline PUBLISHED transition from `add-media-processing-pipeline`.
- Backend: new public endpoint `POST /api/v1/vitals` (rate-limited, no auth required), upload-to-visible histogram buckets and failed-processing counter in the worker, histogram buckets for SLO thresholds.
- Web: `web-vitals` library, beacon reporting on page hide.
- Infra: Terraform `grafana` provider (Grafana Cloud API token as a secret variable), new root module `infra/terraform/monitoring/` with dashboards JSON under `infra/terraform/monitoring/dashboards/`, runbooks under `docs/runbooks/`.
- Cost: Grafana Cloud free tier; the design keeps metric cardinality within it.
