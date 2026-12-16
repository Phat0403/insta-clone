# Observability

The api and the worker emit traces, metrics and logs. In a deployed environment they go through an
OpenTelemetry Collector on the VM to Grafana Cloud (free tier); locally they can go to an
all-in-one Grafana container. One request can be followed from its Caddy access log line to the
API span tree, the jobs it started, and every log line written on the way.

```mermaid
flowchart LR
  subgraph VM["environment VM (docker compose)"]
    api["api"] -- "OTLP/HTTP :4318<br/>traces, metrics" --> col["otel-collector"]
    worker["worker"] -- "OTLP/HTTP :4318" --> col
    logs[("container log files<br/>/var/lib/docker/containers")] -- "file_log" --> col
    valkey["valkey"] -- "INFO (redis receiver)" --> col
    api & worker & caddy["caddy"] -. "stdout (JSON)" .-> logs
  end
  col -- "OTLP/HTTP + basic auth" --> gc["Grafana Cloud<br/>Tempo · Mimir · Loki"]
```

- Applications send telemetry only to the collector next to them (`http://otel-collector:4318`).
  Changing the backend means changing the collector's exporter and credentials, nothing else
  ([Swapping the backend](#swapping-the-backend)).
- Telemetry never affects serving: the apps keep bounded export queues that drop on overflow, the
  collector refuses data above 80 % of its memory limit and keeps at most 32 MiB for an unreachable
  backend, and a deployment never waits for the collector.
- Without Grafana Cloud credentials the collector does not run and the apps export nothing
  (`APP_TELEMETRY_EXPORT_ENABLED=false`); everything else works unchanged.

## What the backend emits

Configured in each application's `application.yaml` (`management.*`, `app.telemetry.*`) and
[`TelemetryConfiguration`](../backend/common/src/main/java/dev/instaclone/common/telemetry/TelemetryConfiguration.java)
in `common`: Micrometer Tracing with the OpenTelemetry bridge, the OTLP span exporter and the
Micrometer OTLP meter registry, all switched by `app.telemetry.export-enabled`.

Every signal carries the resource attributes `service.name` (`api` or `worker`), `service.version`
(the build revision, the short commit SHA, as in `/api/v1/health`) and `deployment.environment.name`
(`demo`, from `ENVIRONMENT`; the collector also sets it).

### Traces

| Span | Name | Attributes |
|---|---|---|
| HTTP request (server) | `http get /api/v1/posts/{postId}` | `method`, `uri` (route template), `status`, `outcome`, `exception`, `http.url` |
| JDBC | `connection`, `query` | `jdbc.query[0]` (SQL with `?` placeholders, never the bound values), `jdbc.datasource.name` |
| Valkey command | `get`, `zadd`, `ping`, ... | `db.system=redis` (no command arguments) |
| Job (consumer) | `job <type>`, e.g. `job post.process-media` | `job.id`, `job.type`, `job.attempt` |
| Application | `feed.read`, `feed.fanout`, `media.process`, `likes.flush`, ... | low-cardinality tags of the observation |

Not recorded: requests to `/actuator/**` (container health checks every few seconds), Spring
Security's filter-chain spans, database calls outside a trace (job polling), Valkey commands outside
a trace (dropped before export).

**Incoming context.** A valid W3C `traceparent` header is continued (same trace id, sampled flag
kept); a malformed one starts a new trace and the request is served normally. Only W3C is
accepted (no B3). The API accepts `traceparent` from the internet, so a client can choose its
trace id and sampling decision; acceptable for the demo.

**Trace id for clients.** Every API response, errors included, has `X-Trace-Id: <32 hex>`, readable
by the web app (CORS `Access-Control-Expose-Headers`). Quote it in bug reports; search it in
Grafana ([Finding a request](#finding-a-request)).

### Sampling

Parent-based ratio sampling: a request with an incoming `traceparent` keeps its decision; new
traces are recorded with probability `TRACING_SAMPLING_PROBABILITY` (default `1.0`, everything:
the demo has little traffic). Per environment it is the Terraform variable
`tracing_sampling_probability` of the environment module (written to the VM metadata `app-env`,
applied at the next deployment), e.g. `0.1` for a load-test environment. Unsampled requests still
get an `X-Trace-Id`, but no spans are exported for them.

### Metrics

Pushed over OTLP every 30 s, cumulative, durations in seconds. Micrometer names are kept; Grafana
Cloud stores them Prometheus-style: dots become underscores and the unit and type are appended
(see [Metric names](#metric-names-in-grafana)). Exported: `http.server.requests`, JVM memory, GC,
threads, CPU, Hikari connection pool, JDBC and Valkey client timers, and every application meter
(`jobs.*`, `media.*`, `feed.*`, `posts.upload_to_visible`, `likes.*`, ...).

Cardinality rules (the free tier allows 10,000 active series):

- HTTP metrics are tagged with the route template (`/api/v1/posts/{postId}`), never the raw path.
  Unmatched paths share one value per status: `NOT_FOUND` (404) or `UNKNOWN` (e.g. a 401 before
  routing).
- Histogram buckets only where percentiles are needed: `http.server.requests` (5 ms to 10 s,
  50 buckets), `feed.read`, `media.process`, `feed.fanout`, `posts.upload_to_visible`,
  `feed.publish_to_timeline`. Every other timer exports count, sum and max only.
- Never tag a meter with ids, user input or anything unbounded; put such values on spans
  (`highCardinalityKeyValue`).

### Logs

The apps log to stdout only. In the `cloud` profile (or locally with `LOG_FORMAT=json`) every event
is one JSON line
([`JsonLogFormatter`](../backend/common/src/main/java/dev/instaclone/common/telemetry/JsonLogFormatter.java)):

```json
{"timestamp":"2026-12-16T00:59:40.12Z","level":"WARN","logger":"dev.instaclone.api.feed.FeedService","thread":"tomcat-handler-3","message":"timeline unavailable, reading the feed from Postgres: ...","service.name":"api","service.version":"c6a8868","trace_id":"4bf92f3577b34da6a3ce929d0e0e4736","span_id":"00f067aa0ba902b7"}
```

`trace_id`/`span_id` are present when the line is written inside a span; a throwable adds
`error.type`, `error.message`, `error.stack_trace` (in the same line). `LOG_FORMAT=text` gives
plain lines in the cloud too. `docker compose logs api` stays readable with `| jq -r .message`.

The collector tails every container's json-file log, takes `service.name` from the compose service
(so Caddy's access log is `service.name=caddy`), parses the JSON lines into attributes, sets the
record's severity, trace id and span id, and uses `message` (Caddy: `msg`) as the body.

### Sensitive data

- No request or response bodies and no headers are logged or put on spans; Spring Security's
  observations are off.
- SQL spans carry the statement with placeholders, never bound values; Valkey spans carry no
  command arguments.
- Caddy logs `Authorization` and `Cookie` as `REDACTED` (its default).
- The collector deletes `http.request.header.authorization`, `...cookie`, `...set-cookie` and any
  attribute whose name contains `password`, `passwd`, `secret`, `token`, `authorization` or `cookie`,
  and masks values that look like a bearer token or a JWT.

Covered by `TelemetryIT` (no `Authorization`/`Cookie` value or bound SQL value in spans, logs or
the OTLP export) and the collector check below.

## Metric names in Grafana

What Grafana Cloud (Mimir) and the local Prometheus show for the Micrometer names (checked against
the local `grafana/otel-lgtm` Prometheus; Grafana Cloud uses the same OTLP translation):

| Micrometer | Type | Prometheus series |
|---|---|---|
| `http.server.requests` | timer, histogram | `http_server_requests_seconds_bucket`/`_count`/`_sum`, `http_server_requests_max_seconds` |
| `jvm.memory.used` | gauge (bytes) | `jvm_memory_used_bytes{area, id}` |
| `jvm.gc.pause` | timer | `jvm_gc_pause_seconds_count`/`_sum` |
| `jvm.threads.live` | gauge | `jvm_threads_live` |
| `process.cpu.usage` | gauge | `process_cpu_usage` |
| `hikaricp.connections.active` | gauge | `hikaricp_connections_active` |
| `jobs.backlog`, `jobs.dead` | gauge | `jobs_backlog{type}`, `jobs_dead{type}` |
| `jobs.oldest.age` | gauge (seconds) | `jobs_oldest_age_seconds{type}` |
| `jobs.executions` | counter | `jobs_executions_total{type, outcome}` |
| `jobs.duration` | timer | `jobs_duration_seconds_count`/`_sum{type}` |
| `posts.upload_to_visible` | timer, histogram | `posts_upload_to_visible_seconds_bucket` |
| `media.process` | timer, histogram | `media_process_seconds_bucket{error}` |
| `feed.read` | timer, histogram | `feed_read_seconds_bucket{strategy}` |
| `feed.timeline.reads` | counter | `feed_timeline_reads_total{result}` |
| `feed.fanout` | timer, histogram | `feed_fanout_seconds_bucket{fanout_mode}` |
| `feed.fanout.entries` | counter | `feed_fanout_entries_total` |
| `redis.memory.used` (collector) | gauge | `redis_memory_used_bytes` |

Rules: `.` → `_`; a tag `fanout.mode` becomes the label `fanout_mode`; the unit is appended
(`_seconds`, `_bytes`); counters end in `_total`; histograms add `_bucket`/`_count`/`_sum`.
`job` is the service name (`api`, `worker`). Resource attributes (version, environment) are in
`target_info`, e.g. `http_server_requests_seconds_count * on (job, instance) group_left (service_version) target_info`.

## Collector on the VM

[`deploy/otel-collector/config.yaml`](../deploy/otel-collector/config.yaml), started by the overlay
[`deploy/compose.prod.otel.yaml`](../deploy/compose.prod.otel.yaml) (picked up like every
`compose.prod.*.yaml`):

- Receivers: `otlp` (gRPC 4317, HTTP 4318, on the compose network only, never published),
  `file_log` on `/var/lib/docker/containers/*/*-json.log` (mounted read-only, positions kept in the
  `otel-collector-data` volume so a restart neither loses nor repeats lines), `redis` (Valkey INFO
  every 30 s).
- Processors: `memory_limiter` (80 % of the container's 256 MB), `resource` (`deployment.environment.name`),
  `attributes` and `redaction` (see [Sensitive data](#sensitive-data)).
- Exporter: `otlp_http` to `GRAFANA_OTLP_ENDPOINT` with basic auth (`GRAFANA_INSTANCE_ID` /
  `GRAFANA_OTLP_TOKEN`), batching in the exporter, a 32 MiB queue (new data is dropped while it is
  full) and retries for at most 5 minutes.
- Runs as root only to read Docker's root-owned log files: no capabilities, read-only filesystem,
  no published ports. The image has no shell, so there is no container healthcheck; the
  `health_check` extension answers on port 13133 inside the network.

`render-env.sh` enables it: with the overlay in the bundle and the three Grafana secrets readable,
it adds profile `otel` to `COMPOSE_PROFILES` and writes `APP_TELEMETRY_EXPORT_ENABLED=true`;
otherwise it prints `telemetry export off` and writes `false`. `deploy.sh` starts the collector
with Caddy and Valkey but does not wait for it, and a collector that fails to start is logged, not
a failed release.

On the VM:

```sh
cd /opt/insta
sudo docker compose ps otel-collector
sudo docker compose logs --tail 50 otel-collector
sudo docker compose exec api wget -qO- http://otel-collector:13133   # {"status":"Server available",...}
grep -E '^(COMPOSE_PROFILES|APP_TELEMETRY_EXPORT_ENABLED)=' .env      # as root
```

Checked locally with a mock OTLP sink (a second collector writing to a file), telemetrygen and two
containers printing application- and Caddy-style JSON lines: traces, metrics (including the Valkey
ones) and logs arrived with `deployment.environment.name` set; `http.request.header.authorization`,
`user.password` and a `refresh_token` log field were removed, a bearer token in a log field was
masked; app log records carried the trace and span id, `service.version` and severity; the
collector used 77 MiB of its 256 MiB.

### Swapping the backend

Edit `exporters.otlp_http/grafana` (endpoint, auth) in `deploy/otel-collector/config.yaml`, or add
another exporter to the pipelines, and redeploy (or restart the collector with the new file). The
applications are not touched. For example GCP Cloud Trace / Managed Prometheus through the
`googlecloud` exporters, or any OTLP backend through another `otlp_http` exporter. Credentials go
into new optional runtime secrets ([Grafana Cloud credentials](#3-store-the-credentials)).

## Grafana Cloud setup (owner, once per environment)

### 1. Create the stack

Sign up at [grafana.com](https://grafana.com/auth/sign-up/create-user) (free plan) and create a
stack, e.g. `insta-demo`, in the region closest to the VM (`Singapore`/`ap-southeast-1` for the
demo). Its Grafana is `https://<stack>.grafana.net`.

### 2. OTLP endpoint, instance id and token

1. grafana.com → **My Account** → your stack → **OpenTelemetry** tile → **Configure**.
2. Note the **OTLP Endpoint** (`https://otlp-gateway-prod-<region>.grafana.net/otlp`) and the
   **Instance ID** (a number).
3. On the same page, **Password / API Token** → **Generate now** (or **Administration → Users and
   access → Cloud access policies** in the stack: create a policy for the stack with scopes
   `metrics:write`, `logs:write`, `traces:write`, then **Add token**). Copy the token
   (`glc_...`); it is shown once.

### 3. Store the credentials

Terraform created the empty secrets `<env>-grafana-otlp-endpoint`, `<env>-grafana-instance-id`,
`<env>-grafana-otlp-token` (readable only by the VM). Add the values (no trailing newline; the
values never enter Terraform state):

```sh
printf '%s' 'https://otlp-gateway-prod-ap-southeast-1.grafana.net/otlp' | gcloud secrets versions add demo-grafana-otlp-endpoint --data-file=-
printf '%s' '<instance id>' | gcloud secrets versions add demo-grafana-instance-id --data-file=-
printf '%s' '<glc_ token>'  | gcloud secrets versions add demo-grafana-otlp-token --data-file=-
```

Then redeploy the running release (Actions → Deploy → Run workflow with its SHA, or on the VM
`sudo bash /opt/insta/$(cat /opt/insta/release/current)/scripts/deploy.sh $(cat /opt/insta/release/current)`).
The deploy log shows `render-env: wrote ... GRAFANA_OTLP_ENDPOINT GRAFANA_INSTANCE_ID GRAFANA_OTLP_TOKEN`
and no `telemetry export off`. Rotating the token: add a new version, redeploy, then disable the old
version (`gcloud secrets versions disable <n> --secret demo-grafana-otlp-token`) and delete the old
token in Grafana Cloud.

### 4. Dashboards

The dashboards are JSON in [`deploy/grafana/dashboards/`](../deploy/grafana/dashboards/): `insta /
Overview` (API requests, errors, duration; JVM, pool), `insta / Job queue`, `insta / Media pipeline`,
`insta / Feed and fan-out`. Upload (create or update, folder `insta`):

1. In the stack's Grafana: **Administration → Users and access → Service accounts → Add service
   account**, role **Editor**; then **Add service account token** and copy it (`glsa_...`).
2. ```sh
   GRAFANA_URL=https://<stack>.grafana.net GRAFANA_SA_TOKEN=glsa_... bash deploy/scripts/grafana-dashboards.sh
   ```

Edit the JSON files (or edit in Grafana, then **Export → Export as JSON** into the file with the
same `uid`) and run the script again. It also works against the local Grafana.

### 5. Logs to traces

Loki stores the log records' trace id as the structured metadata field `trace_id`. In the stack's
Grafana: **Connections → Data sources → grafanacloud-<stack>-logs → Derived fields → Add**: name
`TraceID`, type **Label**, label `trace_id`, **Internal link** on, data source
`grafanacloud-<stack>-traces`, query `${__value.raw}`. Each log line with a trace id then links to its
trace. For the other direction, in **grafanacloud-<stack>-traces → Trace to logs** pick the logs
data source, tags `service.name` as `service_name`, and enable **Filter by trace ID**.

## Finding a request

- **By trace id** (from `X-Trace-Id` or a log line): Explore → traces data source → TraceQL
  `<trace id>` (or paste it in the trace id field). The tree shows the server span, its JDBC and
  Valkey spans, and the `job ...` spans of the work it enqueued.
- **Its logs:** Explore → logs data source → `{service_name="api"} | trace_id="<trace id>"`
  (`service_name=~"api|worker"` to include the jobs).
- **From Caddy:** `{service_name="caddy"} | status >= 500` (Caddy's fields are structured
  metadata; nested ones are flattened, e.g. `request_uri`). Caddy does not trace, so match the
  API's lines by time and path.
- **Slow routes:** dashboard `insta / Overview`, or
  `histogram_quantile(0.95, sum by (le, uri) (rate(http_server_requests_seconds_bucket{job="api"}[5m])))`.

## Asynchronous work: the trace propagation contract

Work handed to another thread or process (the outbox job queue) continues the trace of the code
that created it, as a child span, so a request, its jobs and the jobs those enqueue are one trace.
[`TraceContexts`](../backend/common/src/main/java/dev/instaclone/common/jobs/TraceContexts.java):

- `capture()`: the current span as W3C strings, `traceparent` and, when present, `tracestate`
  (empty map outside a span). Call it where the work is handed off, inside the span that causes it,
  and store both strings with the work (`jobs.traceparent`, `jobs.tracestate`: `text`, nullable).
- `startChild(name, kind, traceparent, tracestate)`: a started span, child of the stored context;
  with a missing or invalid context, the root of a new trace (an invalid one logs a warning). The
  caller puts it in scope, records an error and ends it.
- Parent-child, not span links: the trace is literally one tree. Baggage is not carried.

The example below is compiled and run as
[`TraceContextsTest`](../backend/common/src/test/java/dev/instaclone/common/jobs/TraceContextsTest.java):

```java
// Where the work is handed off (inside the request's span), e.g. JobQueue.enqueue:
Map<String, String> context = traces.capture();
storedTraceparent = context.get(TraceContexts.TRACEPARENT);
storedTracestate = context.get(TraceContexts.TRACESTATE);

// Where it runs later, on any thread or process, e.g. JobRunner:
Span span = traces.startChild("job " + type, Span.Kind.CONSUMER, traceparent, tracestate);
try (Tracer.SpanInScope scope = tracer.withSpan(span)) {
    work.run();
} catch (RuntimeException e) {
    span.error(e);
    throw e;
} finally {
    span.end();
}
```

Inside the work, observations, JDBC and Valkey spans and log lines all belong to that span.

## Local view

```sh
docker compose -f deploy/compose.dev.yaml --profile observability up -d lgtm   # Grafana on http://localhost:3000
cd backend
APP_TELEMETRY_EXPORT_ENABLED=true ./mvnw -pl api spring-boot:run              # exports to localhost:4318
```

Open http://localhost:5173/status (the web status page calls `/api/v1/health`), then in Grafana
→ Explore → Tempo → Search: the `http get /api/v1/health` trace with its `connection` and `ping`
spans; Prometheus: `http_server_requests_seconds_count`. `LOG_FORMAT=json` shows the cloud log
format. For the compose `app` profile containers set `APP_TELEMETRY_EXPORT_ENABLED=true` in
`deploy/.env` (they export to `http://lgtm:4318`). The dashboards can be uploaded to this Grafana
with the script (create a service account token there first). Without the profile, local runs
export nothing and log nothing about telemetry.

## Free-tier limits

At the time of writing: 10,000 active metric series, 50 GB of logs, 50 GB of traces, 14 days of
retention. Check usage in grafana.com → **My Account → your stack → Usage** (or the
stack's **Administration → Cost management**). The demo needs roughly: series 1,000-3,000
(`http.server.requests` buckets per active route and status dominate), logs and traces well below
1 GB a month at demo traffic. Before a load test, lower `tracing_sampling_probability` for that
environment.

## Resilience check

How to verify that telemetry outages do not affect serving (on the VM):

```sh
sudo docker compose stop otel-collector
for i in $(seq 1 300); do curl -s -o /dev/null -w '%{http_code}\n' https://<api-hostname>/api/v1/health; sleep 1; done | sort | uniq -c   # all 200
sudo docker stats --no-stream api worker                                                                  # below mem_limit
sudo docker compose start otel-collector                                                                  # export resumes within a minute
```

While the collector is down the apps log a warning per failed export batch and drop the data once
their queues (2,048 spans; one metrics step) are full.
