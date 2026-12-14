package dev.instaclone.worker.jobs;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class IdempotentHandlerContractTest {

    record Payload(long postId) {
    }

    /** Counts something per post; subclasses decide what a repeated delivery does. */
    abstract static class Counter implements JobHandler<Payload> {
        final Map<Long, Integer> counts = new HashMap<>();

        @Override
        public String type() {
            return "test.count";
        }

        @Override
        public Class<Payload> payloadType() {
            return Payload.class;
        }
    }

    /** Remembers which jobs it applied, like a dedup table keyed by the job id. */
    static final class DedupingCounter extends Counter {
        final Map<Long, Long> applied = new HashMap<>();

        @Override
        public void handle(JobContext context, Payload payload) {
            if (applied.putIfAbsent(context.jobId(), payload.postId()) == null) {
                counts.merge(payload.postId(), 1, Integer::sum);
            }
        }
    }

    /** Increments on every delivery: a duplicate delivery counts twice. */
    static final class NaiveCounter extends Counter {
        @Override
        public void handle(JobContext context, Payload payload) {
            counts.merge(payload.postId(), 1, Integer::sum);
        }
    }

    @Test
    void anIdempotentHandlerPasses() throws Exception {
        DedupingCounter handler = new DedupingCounter();

        IdempotentHandlerContract.assertIdempotent(handler, new JobContext(1, "test.count", 1, 10), new Payload(7),
                () -> Map.copyOf(handler.counts));
    }

    @Test
    void aNonIdempotentHandlerFails() {
        NaiveCounter handler = new NaiveCounter();

        assertThatThrownBy(() -> IdempotentHandlerContract.assertIdempotent(handler,
                new JobContext(1, "test.count", 1, 10), new Payload(7), () -> Map.copyOf(handler.counts)))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("state after running job 1 twice");
    }
}
