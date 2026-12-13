# Spec Delta

## Purpose

Makes the running backend observable: every request and background activity produces traces, metrics and correlated structured logs that reach a hosted telemetry backend, and trace context can be carried across asynchronous work so one trace follows a request through later processing.

## ADDED Requirements

### Requirement: Request tracing
The API SHALL record a trace for every sampled HTTP request, with a server span carrying the HTTP method, route template and response status, and child spans for each database and cache operation performed while handling it.

#### Scenario: Health request traced
- **WHEN** a client calls `GET /api/v1/health` and the request is sampled
- **THEN** the telemetry backend contains a trace with a server span for route `/api/v1/health` with status 200 and child spans for the database and cache checks

### Requirement: Incoming trace context continued
When a request carries a valid W3C `traceparent` header, the API SHALL continue that trace instead of starting a new one; when the header is missing or malformed, it SHALL start a new trace and process the request normally.

#### Scenario: Valid traceparent
- **WHEN** a client sends a request with `traceparent` containing trace id `4bf92f3577b34da6a3ce929d0e0e4736`
- **THEN** the API's server span belongs to trace `4bf92f3577b34da6a3ce929d0e0e4736`

#### Scenario: Malformed traceparent
- **WHEN** a client sends a request with `traceparent: garbage`
- **THEN** the request succeeds and its server span starts a new trace

### Requirement: Trace id returned to clients
Every API response, including error responses, SHALL include an `X-Trace-Id` header containing the trace id of the request, readable by the web app across origins.

#### Scenario: Error response carries trace id
- **WHEN** a client calls an unknown API path and receives HTTP 404
- **THEN** the response has an `X-Trace-Id` header whose value is the trace id recorded for that request

### Requirement: Structured correlated logs
The API and worker SHALL write each log event as a single-line JSON object containing timestamp, level, logger, message, service name and version, and, when emitted within a trace, the `trace_id` and `span_id`.

#### Scenario: Log line inside a request
- **WHEN** the API logs a message while handling a request with trace id `T`
- **THEN** the log line is valid JSON with `trace_id` equal to `T` and a non-empty `span_id`

#### Scenario: Logs searchable by trace id
- **WHEN** the owner searches the hosted log store for trace id `T` of a deployed request
- **THEN** the log lines of that request are returned

### Requirement: Sensitive data excluded from telemetry
Logs, span attributes and metric labels MUST NOT contain passwords, tokens, `Authorization` or `Cookie` header values, refresh tokens, or SQL bound parameter values.

#### Scenario: Authorization header not recorded
- **WHEN** a client sends a request with `Authorization: Bearer secret-value`
- **THEN** `secret-value` appears in no exported log, span or metric

### Requirement: Application metrics exported
The API and worker SHALL export HTTP server metrics (request count, errors, latency histogram), JVM, thread and connection-pool metrics, and every application-defined meter under its defined name, at least once per minute.

#### Scenario: Custom meter reaches backend
- **WHEN** the application registers a counter named `demo.ping` and increments it
- **THEN** the hosted metrics store shows a series derived from `demo.ping` within two minutes

#### Scenario: Latency percentiles available
- **WHEN** API requests have been served for five minutes
- **THEN** the hosted metrics store can compute the p99 latency of a route from the exported histogram

### Requirement: Bounded metric cardinality
HTTP metrics SHALL be labeled by route template, not by raw path, and unmatched paths SHALL share a single label value, so that request paths with identifiers do not create new series.

#### Scenario: Identifiers in path
- **WHEN** clients request 1,000 different non-existent paths
- **THEN** the number of exported HTTP metric series does not grow by more than one per status code

### Requirement: Telemetry identifies its source
All exported traces, metrics and logs SHALL carry the service name (`api`, `worker`), the service version (the build version) and the deployment environment name.

#### Scenario: Filter by version
- **WHEN** the owner filters traces by service `api` and the currently deployed version
- **THEN** only traces from that release are shown

### Requirement: Telemetry routed through a collector
Applications SHALL send telemetry only to the collector running next to them; changing the hosted telemetry backend SHALL require changing only the collector's configuration and credentials, not the applications.

#### Scenario: Backend swapped
- **WHEN** the collector's export destination is changed to another OTLP-compatible backend and the collector is restarted
- **THEN** new telemetry arrives at the new backend without redeploying the API or worker

### Requirement: Telemetry outages do not affect serving
When the collector or the hosted backend is unavailable, the API and worker SHALL keep serving with unchanged responses, buffer only a bounded amount of telemetry and drop the excess, and resume exporting when it recovers.

#### Scenario: Collector down
- **WHEN** the collector is stopped and clients keep calling the API for five minutes
- **THEN** all requests succeed, application memory stays within its limit, and telemetry export resumes after the collector restarts

### Requirement: Configurable trace sampling
The trace sampling ratio SHALL be configurable per environment without a code change, and a request whose incoming context is marked sampled or not sampled SHALL keep that decision.

#### Scenario: Sampling lowered
- **WHEN** the environment's sampling ratio is set to 0.1 and 1,000 requests without incoming context are served
- **THEN** approximately 10% of them produce exported traces

### Requirement: Trace context capture for asynchronous work
The backend SHALL provide a way to capture the current trace context as a W3C `traceparent` string that can be persisted with deferred work.

#### Scenario: Capture inside a request
- **WHEN** code handling a request with trace id `T` captures the current context
- **THEN** it obtains a valid `traceparent` string containing trace id `T` and the current span id

### Requirement: Trace context restore for asynchronous work
Work executed later from a captured `traceparent` SHALL run in a new span that belongs to the captured trace with the captured span as its parent, regardless of thread or process; a missing or invalid `traceparent` SHALL start a new trace without failing the work.

#### Scenario: Restore without ambient context
- **WHEN** work is executed on a thread with no active trace using a `traceparent` captured during request trace `T`
- **THEN** the work's span is part of trace `T` and its parent is the captured span

#### Scenario: Invalid captured context
- **WHEN** work is executed with an empty or malformed `traceparent`
- **THEN** the work runs to completion in a new trace and a warning is logged

### Requirement: Local telemetry view
Developers SHALL be able to start a local telemetry backend with one documented command and see traces, metrics and logs of locally running API and worker; with it stopped, local runs SHALL work without telemetry errors affecting them.

#### Scenario: Local trace visible
- **WHEN** a developer starts the local telemetry profile, runs the API with export enabled and opens the web status page
- **THEN** the health request's trace is visible in the local telemetry UI
