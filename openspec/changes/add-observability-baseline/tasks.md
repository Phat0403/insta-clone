# Tasks

## 1. Tracing and metrics in the backend

- [x] 1.1 Add the `common` telemetry auto-configuration (OTel bridge, OTLP span exporter, OTLP meter registry, export toggle, sampling from env, parent-based W3C propagation, resource attributes service name/version/environment) and the local `observability` compose profile with `grafana/otel-lgtm`; verify that with the profile running and export enabled, a call to `/api/v1/health` shows a trace and `http.server.requests` metrics in local Grafana. (Verified with the `grafana/otel-lgtm` image of the profile and the built api jar: trace `http get /api/v1/health` with `connection` and `ping` children in Tempo, `http_server_requests_seconds_*` in Prometheus. Boot 4.2 names: `management.opentelemetry.otlp.endpoint`, `management.tracing.export.otlp.enabled`, `management.otlp.metrics.export.*`, starter `spring-boot-starter-opentelemetry`.)
- [x] 1.2 Add JDBC (without bound values) and Valkey observations; verify with an in-memory span exporter IT that a health request produces a server span with route and status plus database and cache child spans, and that no span attribute contains a bound parameter value.
- [x] 1.3 Verify incoming context handling with ITs: a valid `traceparent` is continued (same trace id), a malformed one starts a new trace and the request still returns 200, an unsampled incoming flag produces no exported span.
- [x] 1.4 Configure percentile histograms for `http.server.requests` only and confirm unmatched paths use one `uri` value; verify with an IT that 100 distinct unknown paths add at most one series per status, and that a test counter `demo.ping` appears in the exported metrics.
- [x] 1.5 Add the `X-Trace-Id` response filter and expose the header in CORS; verify ITs for a 200 and a 404 problem+json response carrying the request's trace id, and a CORS response listing `X-Trace-Id` in exposed headers.

## 2. Structured logs

- [x] 2.1 Switch `cloud` (and `LOG_FORMAT=json` local) logging to single-line JSON with `trace_id`, `span_id`, `service.name`, `service.version`; verify with an output-capture test that a log line inside a request parses as JSON and carries the request's trace id. (`TelemetryIT` captures the line with its own appender using the formatter `LOG_FORMAT=json` selects: Logback is configured once per test JVM, so the console format of a cached context cannot be relied on.)
- [x] 2.2 Ensure credentials never reach logs or spans (no header logging, masked sensitive properties, no request-body logging); verify with a test sending `Authorization: Bearer secret-value` and a `Cookie` that neither value appears in captured logs or exported spans.

## 3. Async propagation contract

- [x] 3.1 Implement trace context capture (`traceparent` string of the current span) and restore-and-run (child span, error recording, new trace + warning on invalid input) in `common`; verify unit tests: capture inside a span returns a valid `traceparent`, restore on another thread yields the same trace id with the captured span as parent, empty/malformed input runs the work in a new trace and logs a warning. (Done in `add-outbox-job-queue`, which needed it first: `common/jobs/TraceContexts` plus the Micrometer Tracing OpenTelemetry bridge without an exporter; verified by its job tracing IT. This change adds export, sampling from env and the other tasks.)
- [x] 3.2 Document the contract (when to capture, column type, parent-child semantics, no baggage) in `docs/observability.md`; verify the documented example compiles as a test snippet.

## 4. Collector and Grafana Cloud

- [ ] 4.1 Add Terraform secrets `<env>-grafana-otlp-endpoint`, `<env>-grafana-instance-id`, `<env>-grafana-otlp-token` (label `runtime-env=true`, accessor for the VM identity only) to the environment module and document creating the Grafana Cloud stack/token; verify `terraform plan` shows only the new secrets and `gcloud secrets versions access` works from the VM after adding values.
- [x] 4.2 Write `deploy/otel-collector/config.yaml` (otlp + filelog receivers, memory_limiter, resource, redaction, batch, otlphttp with basicauth, bounded sending queue, health check) and `deploy/compose.prod.otel.yaml`; verify locally with a mock OTLP sink that traces, metrics and parsed JSON logs arrive with `deployment.environment.name` set and an `authorization` attribute removed. (Batching is exporter-level: the `batch` processor is deprecated in collector 0.167. The collector is enabled per environment by render-env.sh once the Grafana secrets have values; see docs/observability.md#collector-on-the-vm.)
- [ ] 4.3 Deploy the collector to the demo VM (via the deployment pipeline's overlay discovery, or manually with `docker compose -f compose.prod.otel.yaml up -d` if the pipeline is not yet in place); verify in Grafana Cloud that API traces, `http_server_requests_seconds` metrics and API/Caddy logs from `demo` arrive and that searching logs by a trace id returns that request's lines.
- [ ] 4.4 Verify resilience: stop the collector on the VM, drive 5 minutes of requests (simple loop or k6 smoke), confirm all succeed and container memory stays below its limit, restart the collector and confirm export resumes; record the result in `docs/observability.md`.
- [ ] 4.5 Add the job queue panels (backlog, lag = `jobs.oldest.age`, executions by outcome, dead) to the dashboards as code, moved here from `add-outbox-job-queue`; verify the panels show data from a local run with the collector, and that a `demo-jobs` request (see `docs/runbooks/job-queue.md`) appears in Grafana Cloud as one trace with the request span and its `job demo.echo` span.
- [ ] 4.6 Add media pipeline panels (`posts.upload_to_visible` p50/p95, `media.process` duration, `post.process-media` backlog and dead) to the dashboards as code, moved here from `add-media-processing-pipeline`; verify on the demo that creating a post shows one trace in Grafana Cloud with the create-post request span, `job post.process-media` with its `media.process` children, and `job post.published`.
- [ ] 4.7 Add a feed/fan-out row to the dashboards as code (`feed.read` p95 by `strategy`, `feed.timeline.reads` hit ratio, `feed.timeline.rebuild` and `feed.timeline.fallback` rates, `feed.fanout` duration, `feed.fanout.entries`, `feed.publish_to_timeline` p95, Valkey `used_memory`), moved here from `add-fanout-timelines`; verify on the demo that a published post's trace shows `feed.fanout` under `job post.published` in Grafana Cloud and every panel has data after one feed read and one post.

## 5. Documentation

- [ ] 5.1 Complete `docs/observability.md` (architecture diagram, Grafana Cloud setup, Loki derived field for log -> trace, metric naming as seen in Grafana, sampling knob, free-tier limits and how to check usage, swapping the backend by collector config); verify each documented query and command was run once.

## 6. Integration check

- [ ] 6.1 On the deployed demo: open `https://insta.<domain>`, take the `X-Trace-Id` of the health request from the browser dev tools, find the trace in Grafana Cloud (server span + DB/cache spans, service version = deployed SHA), jump to its logs, and confirm API and worker JVM metrics are present for the `demo` environment.

## Workflow follow-up

- Archive the change with `openspec archive add-observability-baseline` after review is complete.
- Verify the archived `openspec/specs/observability/spec.md` has the Purpose and all requirements.
