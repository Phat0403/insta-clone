package dev.instaclone.worker.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.jobs.JobQueue;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

class JobObservabilityIT extends JobsIntegrationTest {

    @Autowired
    InMemorySpanExporter spans;

    @Autowired
    SdkTracerProvider tracerProvider;

    @LocalServerPort
    int managementPort;

    @Test
    void aRequestItsJobAndAChainedJobShareOneTrace() {
        spans.reset();
        startRunner("traced",
                TestHandler.of("test.first", Payload.class, (context, payload) -> queue.enqueue("test.second", payload)),
                TestHandler.of("test.second", Payload.class, (context, payload) -> { }));

        Span request = tracer.spanBuilder().name("GET /api/v1/demo").kind(Span.Kind.SERVER).start();
        try (Tracer.SpanInScope scope = tracer.withSpan(request)) {
            enqueue("test.first", new Payload(1));
        } finally {
            request.end();
        }
        await(Duration.ofSeconds(10), () -> jdbc.queryForObject(
                "SELECT count(*) FROM jobs WHERE type = 'test.second' AND state = 'SUCCEEDED'", Integer.class) == 1);
        tracerProvider.forceFlush().join(5, TimeUnit.SECONDS);

        List<SpanData> finished = spans.getFinishedSpanItems();
        SpanData requestSpan = named(finished, "GET /api/v1/demo");
        SpanData first = named(finished, "job test.first");
        SpanData second = named(finished, "job test.second");
        assertThat(List.of(first.getTraceId(), second.getTraceId())).containsOnly(requestSpan.getTraceId());
        assertThat(first.getParentSpanId()).isEqualTo(requestSpan.getSpanId());
        assertThat(second.getParentSpanId()).isEqualTo(first.getSpanId());
        assertThat(first.getKind()).isEqualTo(io.opentelemetry.api.trace.SpanKind.CONSUMER);
        assertThat(first.getAttributes().asMap().toString()).contains("job.type=test.first", "job.attempt=1");
    }

    @Test
    void gaugesShowBacklogLagAndDeadPerType() {
        jdbc.update("""
                INSERT INTO jobs (id, type, payload, state, attempts, max_attempts, lease_seconds, run_at, created_at, updated_at)
                SELECT 1000 + n, 'test.metrics', '{}', 'PENDING', 0, 10, 300, now() - make_interval(secs => n * 0.4), now(), now()
                FROM generate_series(1, 100) n""");
        jdbc.update("""
                INSERT INTO jobs (id, type, payload, state, attempts, max_attempts, lease_seconds, run_at, created_at, updated_at, finished_at)
                VALUES (2000, 'test.metrics', '{}', 'DEAD', 3, 3, 300, now(), now(), now(), now()),
                       (2001, 'test.metrics', '{}', 'PENDING', 0, 10, 300, now() + interval '1 hour', now(), now(), NULL)""");

        maintenance.refreshGauges();

        assertThat(gauge("jobs.backlog")).isEqualTo(100);
        assertThat(gauge("jobs.oldest.age")).isBetween(39.5, 45.0);
        assertThat(gauge("jobs.dead")).isEqualTo(1);
    }

    @Test
    void failuresAndDeadExecutionsAreCounted() {
        double failures = executions("failure");
        double dead = executions("dead");
        startRunner("counted", TestHandler.of("test.counted", Payload.class, (context, payload) -> {
            throw new IllegalStateException("always");
        }));

        long id = enqueue("test.counted", new Payload(3), JobQueue.Options.DEFAULT.withMaxAttempts(3));
        awaitState(id, "DEAD", Duration.ofSeconds(10));

        assertThat(executions("failure") - failures).isEqualTo(2);
        assertThat(executions("dead") - dead).isEqualTo(1);
    }

    @Test
    void anOperatorRequeuesADeadJobThroughTheManagementEndpoint() throws Exception {
        jdbc.update("""
                INSERT INTO jobs (id, type, payload, state, attempts, max_attempts, lease_seconds, run_at, created_at, updated_at, finished_at, last_error)
                VALUES (3000, 'test.revived', '{"value": 1}', 'DEAD', 10, 10, 300, now(), now(), now(), now(), 'gave up')""");
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpResponse<String> listed = http.send(HttpRequest.newBuilder(URI.create(url("/actuator/jobs?type=test.revived")))
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertThat(listed.statusCode()).isEqualTo(200);
            assertThat(listed.body()).contains("\"id\":\"3000\"", "gave up");

            HttpResponse<String> requeued = http.send(HttpRequest.newBuilder(URI.create(url("/actuator/jobs")))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"id\":\"3000\"}"))
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertThat(requeued.statusCode()).isEqualTo(200);
            assertThat(requeued.body()).contains("\"requeued\":1");
        }
        assertThat(state(3000)).isEqualTo("PENDING");
        assertThat(attempts(3000)).isZero();

        startRunner("revive", TestHandler.of("test.revived", Payload.class, (context, payload) -> { }));
        awaitState(3000, "SUCCEEDED", Duration.ofSeconds(5));
        assertThat(attempts(3000)).isEqualTo(1);
    }

    @Test
    void retentionDeletesOldSucceededJobsAndKeepsDeadOnes() {
        jdbc.update("""
                INSERT INTO jobs (id, type, payload, state, attempts, max_attempts, lease_seconds, run_at, created_at, updated_at, finished_at)
                VALUES (4000, 'test.old', '{}', 'SUCCEEDED', 1, 10, 300, now(), now(), now(), now() - interval '8 days'),
                       (4001, 'test.old', '{}', 'DEAD', 10, 10, 300, now(), now(), now(), now() - interval '8 days'),
                       (4002, 'test.old', '{}', 'SUCCEEDED', 1, 10, 300, now(), now(), now(), now() - interval '6 days')""");

        assertThat(maintenance.deleteOldSucceeded()).isEqualTo(1);

        assertThat(jdbc.queryForList("SELECT id FROM jobs ORDER BY id", Long.class)).containsExactly(4001L, 4002L);
    }

    private double gauge(String name) {
        Gauge gauge = meters.find(name).tag("type", "test.metrics").gauge();
        assertThat(gauge).as(name).isNotNull();
        return gauge.value();
    }

    private double executions(String outcome) {
        Counter counter = meters.find("jobs.executions").tag("type", "test.counted").tag("outcome", outcome).counter();
        return counter == null ? 0 : counter.count();
    }

    private String url(String path) {
        return "http://localhost:" + managementPort + path;
    }

    private static SpanData named(List<SpanData> spans, String name) {
        return spans.stream().filter(s -> s.getName().equals(name)).findFirst()
                .orElseThrow(() -> new AssertionError("no span named " + name + " in " + spans.stream().map(SpanData::getName).toList()));
    }
}
