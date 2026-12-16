package dev.instaclone.common.health;

import io.micrometer.context.ContextExecutorService;
import io.micrometer.context.ContextSnapshotFactory;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Runs a dependency probe with a hard deadline. Drivers can block far longer than any health
 * check should (an unreachable host may hang a socket read indefinitely), so every probe runs on
 * a virtual thread and counts as failed once the deadline passes. The probe runs in the caller's
 * trace context, so its database and cache spans belong to the request that checked.
 */
public final class TimeBoundedCheck {

    private static final ExecutorService EXECUTOR = ContextExecutorService.wrap(
            Executors.newVirtualThreadPerTaskExecutor(), ContextSnapshotFactory.builder().build());

    private TimeBoundedCheck() {
    }

    /** Returns {@code true} only if the probe returned {@code true} before the deadline. */
    public static boolean passes(Callable<Boolean> probe, Duration deadline) {
        Future<Boolean> result = EXECUTOR.submit(probe);
        try {
            return Boolean.TRUE.equals(result.get(deadline.toMillis(), TimeUnit.MILLISECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            result.cancel(true);
            return false;
        } catch (ExecutionException | TimeoutException e) {
            result.cancel(true);
            return false;
        }
    }
}
