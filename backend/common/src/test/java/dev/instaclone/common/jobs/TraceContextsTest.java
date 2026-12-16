package dev.instaclone.common.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelPropagator;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.opentelemetry.api.trace.SpanId;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The asynchronous trace propagation contract as documented in docs/observability.md: the two
 * methods {@link #handOff} and {@link #runLater} are the documented example, verbatim.
 */
class TraceContextsTest {

    private final InMemorySpanExporter exported = InMemorySpanExporter.create();
    private final SdkTracerProvider provider = SdkTracerProvider.builder()
            .addSpanProcessor(SimpleSpanProcessor.create(exported))
            .build();
    private final io.opentelemetry.api.trace.Tracer otel = provider.get("test");
    private final Tracer tracer = new OtelTracer(otel, new OtelCurrentTraceContext(), event -> { });
    private final TraceContexts traces = new TraceContexts(tracer,
            new OtelPropagator(ContextPropagators.create(W3CTraceContextPropagator.getInstance()), otel));

    /** Stands in for a table row: the stored context. */
    private String storedTraceparent;
    private String storedTracestate;

    @AfterEach
    void close() {
        provider.close();
    }

    // --- documented example: hand-off side (inside the request's span) ---
    void handOff() {
        Map<String, String> context = traces.capture();
        storedTraceparent = context.get(TraceContexts.TRACEPARENT);
        storedTracestate = context.get(TraceContexts.TRACESTATE);
    }

    // --- documented example: the side that runs the work later (any thread or process) ---
    void runLater(String type, String traceparent, String tracestate, Runnable work) {
        Span span = traces.startChild("job " + type, Span.Kind.CONSUMER, traceparent, tracestate);
        try (Tracer.SpanInScope scope = tracer.withSpan(span)) {
            work.run();
        } catch (RuntimeException e) {
            span.error(e);
            throw e;
        } finally {
            span.end();
        }
    }

    @Test
    void workRunLaterOnAnotherThreadContinuesTheCapturedTraceAsAChild() throws Exception {
        Span request = tracer.nextSpan().name("POST /api/v1/posts").start();
        try (Tracer.SpanInScope scope = tracer.withSpan(request)) {
            handOff();
        } finally {
            request.end();
        }
        // Flags: sampled (01), plus "random trace id" (02) from SDKs that set it.
        assertThat(storedTraceparent)
                .matches("00-" + request.context().traceId() + "-" + request.context().spanId() + "-0[13]");

        AtomicReference<String> traceInWork = new AtomicReference<>();
        try (var thread = Executors.newSingleThreadExecutor()) {
            CompletableFuture.runAsync(() -> runLater("demo.echo", storedTraceparent, storedTracestate,
                    () -> traceInWork.set(tracer.currentSpan().context().traceId())), thread).get();
        }

        SpanData job = named("job demo.echo");
        assertThat(job.getTraceId()).isEqualTo(request.context().traceId()).isEqualTo(traceInWork.get());
        assertThat(job.getParentSpanId()).isEqualTo(request.context().spanId());
        assertThat(job.getKind()).isEqualTo(io.opentelemetry.api.trace.SpanKind.CONSUMER);
    }

    @Test
    void nothingIsCapturedOutsideASpan() {
        assertThat(traces.capture()).isEmpty();
    }

    @Test
    void anInvalidStoredContextRunsTheWorkInANewTrace() {
        for (String invalid : new String[] {null, "", "garbage", "00-zz-yy-01"}) {
            exported.reset();
            AtomicReference<Boolean> ran = new AtomicReference<>(false);

            runLater("demo.echo", invalid, null, () -> ran.set(true));

            assertThat(ran.get()).as(invalid).isTrue();
            assertThat(SpanId.isValid(named("job demo.echo").getParentSpanId())).as(invalid).isFalse();
        }
    }

    @Test
    void aFailureIsRecordedOnTheSpanAndRethrown() {
        Span request = tracer.nextSpan().name("request").start();
        try (Tracer.SpanInScope scope = tracer.withSpan(request)) {
            handOff();
        } finally {
            request.end();
        }

        assertThatThrownBy(() -> runLater("demo.fail", storedTraceparent, storedTracestate, () -> {
            throw new IllegalStateException("boom");
        })).hasMessage("boom");

        SpanData job = named("job demo.fail");
        assertThat(job.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(job.getTraceId()).isEqualTo(request.context().traceId());
    }

    private SpanData named(String name) {
        List<SpanData> spans = exported.getFinishedSpanItems();
        return spans.stream().filter(span -> span.getName().equals(name)).findFirst()
                .orElseThrow(() -> new AssertionError("no span " + name + " in " + spans));
    }
}
