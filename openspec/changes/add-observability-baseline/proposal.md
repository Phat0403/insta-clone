# Proposal

## Why

Once the demo runs in the cloud, the owner has no way to see what it is doing: no traces, no metrics, only raw container output on a VM reachable through a tunnel. Tier 2 work (feed fan-out, media pipeline, job queue) and its before/after measurements depend on being able to follow one request - and later one asynchronous job chain - end to end. A baseline built on OpenTelemetry, exported through a collector to Grafana Cloud's free tier, gives traces, metrics and correlated logs now and fixes the trace-propagation contract that the outbox job queue will rely on.

## What Changes

- Instrument the API and worker for distributed tracing with W3C trace context (incoming `traceparent` continued, HTTP server, JDBC and cache spans), configurable sampling, and the trace id returned to clients in an `X-Trace-Id` response header.
- Export metrics (HTTP, JVM, connection pool, and any application meters under their Micrometer names) over OTLP.
- Switch all backend logs to one-line JSON with `trace_id`, `span_id`, service name and version; scrub credentials from logs and span attributes.
- Run an OpenTelemetry Collector on the VM (production compose overlay) that receives OTLP traces/metrics, tails container JSON logs, adds environment attributes, redacts sensitive attributes, and exports to Grafana Cloud with bounded memory and queues; the backend is swappable by collector configuration only.
- Define and test the asynchronous trace propagation contract: capture the current context as a W3C `traceparent` string and later restore it so the asynchronous work continues the same trace (used by `add-outbox-job-queue`; the outbox itself is not part of this change).
- Store Grafana Cloud credentials as environment secrets via Terraform.
- Local all-in-one telemetry view (compose `observability` profile) for development.
- `docs/observability.md`: Grafana Cloud setup, finding a trace from a log line, naming conventions, free-tier limits.

## Capabilities

### New Capabilities

- `observability`: Traces, metrics and logs emitted by the backend, their correlation, routing through the collector, protection of sensitive data, resilience to telemetry outages, and the contract for carrying trace context across asynchronous work.

### Modified Capabilities

(none)

## Impact

- Dependencies on earlier changes: `bootstrap-project-skeleton` (api/worker apps, `common` module, local compose), `provision-cloud-infrastructure` (VM, environment module and Secret Manager for Grafana credentials). Deployed through `add-continuous-deployment` (overlay `deploy/compose.prod.otel.yaml` picked up by its deploy scripts, secrets injected via its `runtime-env=true` label convention); until that change lands, the collector is started on the VM with the documented manual command.
- Unblocks: `add-outbox-job-queue` (uses the propagation contract), `add-slo-alerts` (consumes the exported metrics in Grafana Cloud; alerts, dashboards and synthetic checks are managed there, not here).
- Backend: tracing/metrics/logging configuration in `common`, `X-Trace-Id` filter, trace-context capture/restore utility in `common`; CORS exposes `X-Trace-Id`.
- New files: `deploy/otel-collector/config.yaml`, `deploy/compose.prod.otel.yaml`, `docs/observability.md`; Terraform secrets in `infra/terraform/modules/environment/`.
- External systems: Grafana Cloud free tier (owner creates the stack and an access-policy token).
