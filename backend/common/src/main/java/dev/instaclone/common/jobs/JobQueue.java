package dev.instaclone.common.jobs;

import dev.instaclone.common.id.IdGenerator;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Enqueues background jobs in the caller's transaction: the job exists if and only if that
 * transaction commits. Calling it without a transaction throws. The current trace context is
 * stored with the job so its execution continues the same trace.
 *
 * <p>The transaction requirement is on the class, so every public method enforces it (an
 * annotation on one overload would be skipped when the other calls it).
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class JobQueue {

    public static final int MAX_PAYLOAD_BYTES = 64 * 1024;

    /** When, how often and how long a job may run. */
    public record Options(Duration delay, int maxAttempts, Duration lease) {

        public static final Options DEFAULT = new Options(Duration.ZERO, 10, Duration.ofMinutes(5));

        public Options {
            if (delay.isNegative() || maxAttempts < 1 || lease.toSeconds() < 1) {
                throw new IllegalArgumentException("delay >= 0, maxAttempts >= 1 and lease >= 1 s required");
            }
        }

        public Options withDelay(Duration value) {
            return new Options(value, maxAttempts, lease);
        }

        public Options withMaxAttempts(int value) {
            return new Options(delay, value, lease);
        }

        public Options withLease(Duration value) {
            return new Options(delay, maxAttempts, value);
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcClient jdbc;
    private final IdGenerator ids;
    private final TraceContexts traces;

    public JobQueue(JdbcClient jdbc, IdGenerator ids, TraceContexts traces) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.traces = traces;
    }

    public long enqueue(String type, Object payload) {
        return enqueue(type, payload, Options.DEFAULT);
    }

    /**
     * Records a job of {@code type} whose payload (ids only, at most 64 KB as JSON) is handed to
     * that type's handler. Returns the job id, which handlers can use to deduplicate.
     */
    public long enqueue(String type, Object payload, Options options) {
        String json = JSON.writeValueAsString(payload);
        if (json.getBytes(StandardCharsets.UTF_8).length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Job payloads are limited to 64 KB; pass ids, not data");
        }
        Map<String, String> trace = traces.capture();
        long id = ids.next();
        jdbc.sql("""
                INSERT INTO jobs (id, type, payload, state, attempts, max_attempts, lease_seconds, run_at,
                                  traceparent, tracestate, created_at, updated_at)
                VALUES (:id, :type, CAST(:payload AS jsonb), 'PENDING', 0, :maxAttempts, :lease,
                        now() + make_interval(secs => :delay), :traceparent, :tracestate, now(), now())""")
                .param("id", id)
                .param("type", type)
                .param("payload", json)
                .param("maxAttempts", options.maxAttempts())
                .param("lease", (int) options.lease().toSeconds())
                .param("delay", options.delay().toMillis() / 1000.0)
                .param("traceparent", trace.get(TraceContexts.TRACEPARENT))
                .param("tracestate", trace.get(TraceContexts.TRACESTATE))
                .update();
        return id;
    }
}
