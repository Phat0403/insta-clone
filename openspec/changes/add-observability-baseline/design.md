# Design

## Context

The plan fixes the approach: Spring Boot Micrometer Tracing with the OpenTelemetry bridge and OTLP export, Micrometer metrics, an OpenTelemetry Collector on the VM, Grafana Cloud free tier as backend (swappable, e.g. GCP Cloud Trace), JSON logs with `trace_id`/`span_id`, and `traceparent` stored with outbox jobs and restored by the worker. Existing pieces: api/worker apps and the `common` module, local compose (`bootstrap-project-skeleton`); VM, environment Terraform module and Secret Manager (`provision-cloud-infrastructure`); prod compose with overlay discovery (`compose.prod.*.yaml`) and `runtime-env=true` secret injection (`add-continuous-deployment`). Later, `add-slo-alerts` manages Grafana alerts, dashboards and synthetic checks with the Terraform Grafana provider in `infra/terraform/monitoring/` and expects Micrometer meters (e.g. `jobs.backlog`, `feed.read`) to arrive in Grafana Cloud under their names.

## Goals / Non-Goals

**Goals:**
- One request is followable from Caddy log -> API span tree -> API logs in Grafana Cloud.
- A tiny, well-tested propagation utility that the job queue change only has to call.
- Stay inside the free tier (10k active metric series, 50 GB logs, 50 GB traces, 14-day retention at the time of writing).

**Non-Goals:**
- Alerts, SLOs, dashboards, synthetic/uptime checks, worker heartbeat metric, frontend tracing and Web Vitals - owned by `add-slo-alerts`.
- The outbox/job table and worker job execution - owned by `add-outbox-job-queue`.
- Profiling, Caddy tracing.

## Decisions

### D1. Instrumentation in `common`
A `common` auto-configuration used by both apps: Micrometer Tracing + OTel bridge with OTLP/HTTP span exporter, Micrometer OTLP meter registry, `datasource-micrometer` style JDBC observation (SQL text without bound values) and Lettuce observation for Valkey. Properties: `app.telemetry.export-enabled` (false in `local` and tests, true in `cloud`), `management.otlp.tracing.endpoint` / `management.otlp.metrics.export.url` default `http://otel-collector:4318/...` in `cloud`, `management.tracing.sampling.probability` from env `TRACING_SAMPLING_PROBABILITY` (default 1.0 for the low-traffic demo), parent-based sampler so incoming sampled flags are honored, W3C propagation only. Resource attributes `service.name` (`spring.application.name` = `api`/`worker`), `service.version` (build version), `deployment.environment.name` from env `APP_ENVIRONMENT`. Alternative: OpenTelemetry Java agent - rejected; plan chooses Micrometer, it avoids a second instrumentation model and works with virtual threads via context propagation that Spring already wires.

### D2. Metrics
OTLP registry pushes every 30 s; Micrometer names are kept (`http.server.requests`), and Grafana Cloud's Prometheus-compatible store exposes them with underscores and unit suffixes (e.g. `http_server_requests_seconds_bucket`) - documented in `docs/observability.md` so `add-slo-alerts` queries match. Percentile histograms enabled only for `http.server.requests` (and future meters that opt in), SLO boundaries left to `add-slo-alerts`. Unknown routes are tagged `uri=UNKNOWN` (Spring default), keeping cardinality bounded. Alternative: Prometheus scrape by the collector - rejected; push over OTLP keeps a single protocol and no extra exposed endpoint.

### D3. Logs
Spring Boot structured logging (`logging.structured.format.console=ecs`-style JSON, or a custom format) customized to emit flat `trace_id`, `span_id`, `service.name`, `service.version`; `local` profile keeps human-readable logs unless `LOG_FORMAT=json`. Apps log to stdout only. The collector's `filelog` receiver tails `/var/lib/docker/containers/*/*-json.log` (read-only mount, collector runs as root with no other privileges), parses the Docker envelope and the inner JSON, promotes `trace_id`/`span_id`/`service.name`, and maps Caddy access logs to `service.name=caddy`. Alternative: OTLP log export from the app - rejected for now; stdout keeps `docker logs` useful and also captures Caddy and crash output.

### D4. Collector
`otel/opentelemetry-collector-contrib` pinned version, `deploy/otel-collector/config.yaml`, service in overlay `deploy/compose.prod.otel.yaml` on the internal network only (ports 4317/4318 not published), memory limit 256 MB. Pipeline: receivers `otlp`, `filelog` -> processors `memory_limiter` (~200 MiB), `resource` (environment), `attributes`/`redaction` (delete `http.request.header.authorization`, `cookie`, `set-cookie`, any attribute matching `password|token|secret`), `batch` -> exporter `otlphttp/grafana` with `basicauth` extension and bounded `sending_queue` + `retry_on_failure` (drop after the queue is full or after 5 minutes). Health check extension used by the container healthcheck. App-side SDK exporters use bounded batch queues (default 2048 spans) that drop on overflow, so a dead collector cannot exhaust app memory. Swapping backend = editing the exporter block and credentials.

### D5. Grafana Cloud credentials
Owner creates the Grafana Cloud stack and an access-policy token with `metrics:write`, `logs:write`, `traces:write`. Terraform (environment module) adds secrets `<env>-grafana-otlp-endpoint`, `<env>-grafana-instance-id`, `<env>-grafana-otlp-token` labeled `runtime-env=true`; values are added with `gcloud secrets versions add` (not in Terraform state). The deploy scripts inject them as `GRAFANA_OTLP_ENDPOINT`, `GRAFANA_INSTANCE_ID`, `GRAFANA_OTLP_TOKEN` for the collector.

### D6. Trace id header
A servlet filter (highest precedence after tracing) sets `X-Trace-Id` on every response, including problem+json errors; CORS `exposed-headers` includes `X-Trace-Id`. Alternative: W3C `traceresponse` header - rejected; still a draft and less obvious for users quoting an id in a bug report. Accepting `traceparent` from the public internet lets clients choose trace ids and sampling; acceptable for a demo, documented (a later change can restrict to trusted origins).

### D7. Async propagation contract
`common` exposes `TraceContexts.capture(): Optional<String>` (W3C `traceparent` of the current span, empty when no span) and `TraceContexts.runInContext(String traceparent, String spanName, Runnable/Callable)` which extracts the context with the W3C propagator, starts a CONSUMER-kind child span, runs the work, records errors on the span, and ends it; invalid/empty input logs a warning and runs in a new root span. Parent-child (not span links) so the plan's single trace "create post -> media processing -> publish -> fan-out" is literally one trace; `tracestate`/baggage are not carried (column stays a single string). Contract documented in `docs/observability.md` for `add-outbox-job-queue`. Tested with an in-memory span exporter: capture in a request, restore on another thread, assert trace id and parent span id.

### D8. Local view
`deploy/compose.dev.yaml` gains profile `observability` running `grafana/otel-lgtm` (Grafana on `127.0.0.1:3000`, OTLP on 4317/4318); running the apps with `APP_TELEMETRY_EXPORT_ENABLED=true` and endpoint `http://localhost:4318` shows traces/metrics locally. Default local runs have export disabled, so no connection errors when the profile is off.

## Risks / Trade-offs

- [Free-tier limits exceeded during load tests] -> Sampling ratio env var (load-test env uses a low ratio), histograms only where needed, cardinality rule; usage page checked in `docs/observability.md`.
- [Collector needs root to read Docker log files] -> Read-only mount, no published ports, pinned image; alternative journald driver documented if this becomes a concern.
- [Log/trace jump not configured in Grafana by default] -> One-time Loki derived-field setup documented (later managed by `infra/terraform/monitoring/`).
- [JDBC spans add overhead in load tests] -> Measured in `add-feed-load-tests`; can be disabled by property.
- [Spring Boot 4 OTel starter/property names differ from Boot 3 docs] -> Task 1.1 verifies exporter wiring with a local collector before building further.

## Open Questions

- None.
