package dev.instaclone.common.jobs;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Carries a trace across an asynchronous boundary as W3C {@code traceparent}/{@code tracestate}
 * strings: capture where work is handed off (inside the current span), restore where it runs
 * (as the parent of a new span). No baggage. Invalid stored values start a new trace.
 */
@Component
public class TraceContexts {

    public static final String TRACEPARENT = "traceparent";
    public static final String TRACESTATE = "tracestate";

    private static final Logger log = LoggerFactory.getLogger(TraceContexts.class);

    private final Tracer tracer;
    private final Propagator propagator;

    public TraceContexts(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /** The current span's context ({@code traceparent} and maybe {@code tracestate}); empty outside a span. */
    public Map<String, String> capture() {
        Span current = tracer.currentSpan();
        Map<String, String> carrier = new HashMap<>();
        if (current != null) {
            propagator.inject(current.context(), carrier, Map::put);
        }
        return carrier;
    }

    /**
     * A started span named {@code name}, child of the stored context when it is valid, otherwise
     * the root of a new trace. The caller puts it in scope and ends it.
     */
    public Span startChild(String name, Span.Kind kind, String traceparent, String tracestate) {
        Span.Builder builder;
        if (traceparent == null || traceparent.isBlank()) {
            builder = tracer.spanBuilder().setNoParent();
        } else {
            Map<String, String> carrier = new HashMap<>();
            carrier.put(TRACEPARENT, traceparent);
            if (tracestate != null) {
                carrier.put(TRACESTATE, tracestate);
            }
            builder = propagator.extract(carrier, Map::get);
        }
        Span span = builder.name(name).kind(kind).start();
        if (traceparent != null && !traceparent.isBlank() && !span.context().traceId().equals(traceIdOf(traceparent))) {
            log.warn("Stored trace context '{}' is not valid; continuing in a new trace", traceparent);
        }
        return span;
    }

    private static String traceIdOf(String traceparent) {
        String[] parts = traceparent.split("-");
        return parts.length == 4 ? parts[1] : "";
    }
}
