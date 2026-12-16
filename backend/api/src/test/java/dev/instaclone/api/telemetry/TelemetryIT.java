package dev.instaclone.api.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import dev.instaclone.api.ApiIntegrationTest;
import dev.instaclone.common.telemetry.JsonLogFormatter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.SpanId;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Traces, metrics and logs as the API emits them: export enabled towards a stand-in collector,
 * spans also kept in memory, {@code LOG_FORMAT=json}.
 */
@TestPropertySource(properties = {
        "app.telemetry.export-enabled=true",
        "management.otlp.metrics.export.step=1s",
        "management.opentelemetry.tracing.export.schedule-delay=200ms",
        "LOG_FORMAT=json"})
@Import({TelemetryIT.Spans.class, TelemetryIT.Probe.class})
@ExtendWith(OutputCaptureExtension.class)
class TelemetryIT extends ApiIntegrationTest {

    private static final OtlpReceiver COLLECTOR = OtlpReceiver.start();
    private static final Duration WAIT = Duration.ofSeconds(15);
    private static final String PROBE = "/api/v1/auth/telemetry-probe";
    private static final String ORIGIN = "http://localhost:5173";

    @DynamicPropertySource
    static void collector(DynamicPropertyRegistry registry) {
        registry.add("app.telemetry.otlp-endpoint", COLLECTOR::url);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Spans {
        @Bean
        InMemorySpanExporter inMemorySpanExporter() {
            return InMemorySpanExporter.create();
        }
    }

    /** A request that logs a line and increments an application counter. */
    @TestComponent
    @RestController
    static class Probe {
        private static final Logger log = LoggerFactory.getLogger(Probe.class);
        private final MeterRegistry meters;

        Probe(MeterRegistry meters) {
            this.meters = meters;
        }

        @GetMapping(PROBE)
        String probe() {
            log.info("telemetry probe");
            meters.counter("demo.ping").increment();
            return "ok";
        }
    }

    @Autowired
    InMemorySpanExporter spans;

    @Autowired
    SdkTracerProvider tracerProvider;

    @Autowired
    MeterRegistry meters;

    @Autowired
    Environment environment;

    @Test
    void aHealthRequestIsATraceWithDatabaseAndCacheSpans() {
        HttpResponse<String> response = get("/api/v1/health");
        assertThat(response.statusCode()).isEqualTo(200);

        List<SpanData> trace = awaitTrace(traceId(response), spans -> spans.size() >= 3);
        SpanData server = server(trace);
        assertThat(server.getAttributes().asMap()).extractingByKeys(key("uri"), key("status"), key("method"))
                .containsExactly("/api/v1/health", "200", "GET");
        List<SpanData> children = trace.stream().filter(span -> span.getParentSpanId().equals(server.getSpanId()))
                .toList();
        assertThat(children).as(names(trace)).anyMatch(span -> attributes(span).containsKey("jdbc.datasource.name"));
        assertThat(children).as(names(trace)).anyMatch(span -> "redis".equals(attributes(span).get("db.system")));
    }

    @Test
    void sqlSpansCarryTheStatementButNoBoundValue() {
        String identifier = "nobody" + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
        HttpResponse<String> response = post("/api/v1/auth/login",
                Map.of("identifier", identifier, "password", "irrelevant password"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(401);

        List<SpanData> trace = awaitTrace(traceId(response),
                spans -> spans.stream().anyMatch(span -> attributes(span).keySet().stream().anyMatch(k -> k.startsWith("jdbc.query"))));
        assertThat(trace).flatExtracting(span -> attributes(span).entrySet().stream()
                        .filter(entry -> entry.getKey().startsWith("jdbc.query")).map(Map.Entry::getValue).toList())
                .anyMatch(sql -> sql.toLowerCase().contains("select") && sql.contains("?"));
        assertThat(allValues(trace)).noneMatch(value -> value.contains(identifier));
    }

    @Test
    void aValidIncomingTraceparentIsContinued() {
        String traceId = randomHex(16);
        String parent = randomHex(8);
        HttpResponse<String> response = get("/api/v1/health", "traceparent", "00-" + traceId + "-" + parent + "-01");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(traceId(response)).isEqualTo(traceId);
        SpanData server = server(awaitTrace(traceId, spans -> true));
        assertThat(server.getParentSpanId()).isEqualTo(parent);
    }

    @Test
    void aMalformedTraceparentStartsANewTrace() {
        HttpResponse<String> response = get("/api/v1/health", "traceparent", "garbage");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(traceId(response)).matches("[0-9a-f]{32}");
        SpanData server = server(awaitTrace(traceId(response), spans -> true));
        assertThat(SpanId.isValid(server.getParentSpanId())).isFalse();
    }

    @Test
    void anUnsampledIncomingRequestIsServedAndExportsNoSpan() {
        String unsampled = randomHex(16);
        HttpResponse<String> response = get("/api/v1/health", "traceparent", "00-" + unsampled + "-" + randomHex(8) + "-00");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(traceId(response)).isEqualTo(unsampled);

        // A sampled request after it: once its spans are exported, the unsampled one's would be too.
        awaitTrace(traceId(get("/api/v1/health")), spans -> true);
        assertThat(spans.getFinishedSpanItems()).noneMatch(span -> span.getTraceId().equals(unsampled));
    }

    @Test
    void errorResponsesCarryTheTraceIdOfTheRequest() {
        HttpResponse<String> response = get("/api/v1/auth/no-such-endpoint");

        assertProblem(response, 404, null);
        SpanData server = server(awaitTrace(traceId(response), spans -> true));
        assertThat(server.getAttributes().asMap()).extractingByKey(key("status")).isEqualTo("404");
    }

    @Test
    void theWebAppCanReadTheTraceIdAcrossOrigins() {
        HttpResponse<String> response = get("/api/v1/health", "Origin", ORIGIN);

        assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).hasValue(ORIGIN);
        assertThat(response.headers().allValues("Access-Control-Expose-Headers"))
                .anySatisfy(exposed -> assertThat(exposed).containsIgnoringCase("X-Trace-Id"));
        assertThat(traceId(response)).matches("[0-9a-f]{32}");
    }

    @Test
    void spansAndMetricsReachTheCollectorWithTheirSource() {
        assertThat(get(PROBE).statusCode()).isEqualTo(200);

        await(() -> COLLECTOR.received("/v1/metrics", "demo.ping"));
        await(() -> COLLECTOR.received("/v1/metrics", "http.server.requests"));
        await(() -> COLLECTOR.received("/v1/traces", PROBE));
        for (String path : List.of("/v1/metrics", "/v1/traces")) {
            assertThat(COLLECTOR.received(path, "service.version")).as(path).isTrue();
            assertThat(COLLECTOR.received(path, "deployment.environment.name")).as(path).isTrue();
        }
        Timer probe = meters.get("http.server.requests").tag("uri", PROBE).timer();
        assertThat(probe.takeSnapshot().histogramCounts()).as("latency histogram buckets").isNotEmpty();
    }

    @Test
    void unknownPathsShareOneSeriesPerStatus() {
        Map<String, Long> before = httpSeriesPerStatus();
        for (int i = 0; i < 100; i++) {
            assertThat(get("/api/v1/auth/unknown-" + UUID.randomUUID()).statusCode()).isEqualTo(404);
            assertThat(get("/api/v1/unknown/" + UUID.randomUUID()).statusCode()).isEqualTo(401);
        }
        Map<String, Long> after = httpSeriesPerStatus();

        for (String status : List.of("404", "401")) {
            assertThat(after.getOrDefault(status, 0L) - before.getOrDefault(status, 0L)).as(status).isLessThanOrEqualTo(1);
        }
    }

    /**
     * The console format is chosen once per test JVM (by whichever context starts logging first),
     * so the line is formatted by an appender of its own, with the formatter LOG_FORMAT=json selects.
     */
    @Test
    void aLogLineInsideARequestIsJsonWithTheRequestsTraceId() {
        String format = environment.getProperty("logging.structured.format.console");
        assertThat(format).isEqualTo(JsonLogFormatter.class.getName());
        JsonLogFormatter formatter = new JsonLogFormatter(environment);
        List<String> lines = new CopyOnWriteArrayList<>();
        AppenderBase<ILoggingEvent> appender = new AppenderBase<>() {
            @Override
            protected void append(ILoggingEvent event) {
                lines.add(formatter.format(event));
            }
        };
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(Probe.class);
        appender.setContext(logger.getLoggerContext());
        appender.start();
        logger.addAppender(appender);
        HttpResponse<String> response;
        try {
            response = get(PROBE);
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
        assertThat(response.statusCode()).isEqualTo(200);

        String line = lines.stream().filter(l -> l.contains("telemetry probe")).findFirst().orElseThrow();
        assertThat(line.strip()).doesNotContain("\n");
        JsonNode event = JSON.readTree(line);
        assertThat(event.get("trace_id").asString()).isEqualTo(traceId(response));
        assertThat(event.get("span_id").asString()).matches("[0-9a-f]{16}");
        assertThat(event.get("service.name").asString()).isEqualTo("api");
        assertThat(event.get("service.version").asString()).isNotBlank();
        assertThat(event.get("level").asString()).isEqualTo("INFO");
        assertThat(event.get("logger").asString()).isEqualTo(Probe.class.getName());
        assertThat(event.get("timestamp").asString()).isNotBlank();
    }

    @Test
    void credentialsReachNoLogSpanOrExport(CapturedOutput output) {
        HttpResponse<String> bearer = get("/api/v1/me", "Authorization", "Bearer secret-value");
        HttpResponse<String> cookie = post("/api/v1/auth/refresh", null,
                "X-Requested-With", "fetch", "Cookie", "refresh_token=cookie-secret-value");
        assertThat(bearer.statusCode()).isEqualTo(401);
        assertThat(cookie.statusCode()).isEqualTo(401);

        List<SpanData> traces = new ArrayList<>(awaitTrace(traceId(bearer), spans -> true));
        traces.addAll(awaitTrace(traceId(cookie), spans -> true));
        await(() -> COLLECTOR.received("/v1/traces", traceIdBytes(traceId(cookie))));
        assertThat(allValues(traces)).noneMatch(value -> value.contains("secret-value"));
        assertThat(output.getAll()).doesNotContain("secret-value");
        assertThat(COLLECTOR.receivedAnywhere("secret-value")).isFalse();
    }

    /** The exported spans of {@code traceId} once its server span is there and {@code complete} holds. */
    private List<SpanData> awaitTrace(String traceId, Predicate<List<SpanData>> complete) {
        AtomicReference<List<SpanData>> trace = new AtomicReference<>(List.of());
        Predicate<List<SpanData>> done = spans -> spans.stream().anyMatch(span -> span.getKind() == SpanKind.SERVER)
                && complete.test(spans);
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (!done.test(trace.get()) && System.nanoTime() < deadline) {
            pause();
            tracerProvider.forceFlush().join(5, TimeUnit.SECONDS);
            trace.set(spans.getFinishedSpanItems().stream().filter(span -> span.getTraceId().equals(traceId)).toList());
        }
        assertThat(done.test(trace.get())).as("trace %s incomplete: %s", traceId, names(trace.get())).isTrue();
        return trace.get();
    }

    private Map<String, Long> httpSeriesPerStatus() {
        return meters.find("http.server.requests").timers().stream()
                .collect(Collectors.groupingBy(timer -> timer.getId().getTag("status"), Collectors.counting()));
    }

    private static void await(BooleanSupplier condition) {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("condition not met within %s", WAIT).isLessThan(deadline);
            pause();
        }
    }

    private static void pause() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static SpanData server(List<SpanData> trace) {
        return trace.stream().filter(span -> span.getKind() == SpanKind.SERVER).findFirst().orElseThrow();
    }

    private static String traceId(HttpResponse<String> response) {
        return response.headers().firstValue("X-Trace-Id").orElseThrow(() -> new AssertionError("no X-Trace-Id"));
    }

    private static Map<String, String> attributes(SpanData span) {
        return span.getAttributes().asMap().entrySet().stream()
                .collect(Collectors.toMap(entry -> entry.getKey().getKey(), entry -> String.valueOf(entry.getValue())));
    }

    private static List<String> allValues(List<SpanData> trace) {
        return trace.stream()
                .flatMap(span -> Stream.concat(Stream.of(span.getName()), attributes(span).values().stream()))
                .toList();
    }

    private static String names(List<SpanData> trace) {
        return trace.stream().map(span -> span.getName() + attributes(span)).collect(Collectors.joining(", "));
    }

    private static AttributeKey<String> key(String name) {
        return AttributeKey.stringKey(name);
    }

    /** The trace id as it appears in OTLP protobuf (16 raw bytes), as {@link OtlpReceiver} keeps it. */
    private static String traceIdBytes(String traceId) {
        return new String(HexFormat.of().parseHex(traceId), StandardCharsets.ISO_8859_1);
    }

    /** Random non-zero id of {@code bytes} bytes in hex (W3C trace ids are 16 bytes, span ids 8). */
    private static String randomHex(int bytes) {
        byte[] value = new byte[bytes];
        ThreadLocalRandom.current().nextBytes(value);
        value[0] |= 1;
        return HexFormat.of().formatHex(value);
    }
}
