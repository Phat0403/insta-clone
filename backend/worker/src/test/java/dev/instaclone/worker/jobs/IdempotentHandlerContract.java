package dev.instaclone.worker.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.function.Supplier;

/**
 * The contract every job handler test must check: delivery is at least once, so running a
 * handler twice for the same job must leave the same observable state as running it once.
 *
 * <pre>{@code
 * IdempotentHandlerContract.assertIdempotent(handler, new JobContext(42, handler.type(), 1, 10), payload,
 *         () -> jdbc.queryForList("SELECT ... the rows the handler writes ..."));
 * }</pre>
 */
public final class IdempotentHandlerContract {

    private IdempotentHandlerContract() {
    }

    /** Runs the handler, snapshots, runs it again for the same job (next attempt), snapshots, compares. */
    public static <P> void assertIdempotent(JobHandler<P> handler, JobContext context, P payload,
            Supplier<Object> snapshot) throws Exception {
        handler.handle(context, payload);
        Object once = snapshot.get();
        handler.handle(new JobContext(context.jobId(), context.type(), context.attempt() + 1, context.maxAttempts()),
                payload);
        Object twice = snapshot.get();
        assertThat(twice).as("state after running job %d twice", context.jobId()).isEqualTo(once);
    }
}
