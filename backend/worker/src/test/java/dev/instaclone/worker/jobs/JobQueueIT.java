package dev.instaclone.worker.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.instaclone.common.jobs.JobQueue;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.IllegalTransactionStateException;

class JobQueueIT extends JobsIntegrationTest {

    @Test
    void aCommittedJobIsPendingAndCarriesTheActiveTrace() {
        Span span = tracer.nextSpan().name("request").start();
        long id;
        try (Tracer.SpanInScope scope = tracer.withSpan(span)) {
            id = enqueue("test.noop", new Payload(1));
        } finally {
            span.end();
        }

        Map<String, Object> row = jdbc.queryForMap("SELECT state, attempts, traceparent, payload::text AS payload FROM jobs WHERE id = ?", id);
        assertThat(row).containsEntry("state", "PENDING").containsEntry("attempts", 0);
        assertThat((String) row.get("traceparent")).startsWith("00-" + span.context().traceId() + "-" + span.context().spanId());
        assertThat((String) row.get("payload")).isEqualTo("{\"value\": 1}");
    }

    @Test
    void aRolledBackJobNeverExistsAndNoTransactionIsRefused() {
        transactions.executeWithoutResult(status -> {
            queue.enqueue("test.noop", new Payload(2));
            status.setRollbackOnly();
        });

        assertThatThrownBy(() -> queue.enqueue("test.noop", new Payload(3)))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM jobs", Integer.class)).isZero();
    }

    @Test
    void anIdleWorkerStartsANewJobWithinFiveSeconds() throws Exception {
        CountDownLatch handled = new CountDownLatch(1);
        startRunner("idle", TestHandler.of("test.latch", Payload.class, (context, payload) -> handled.countDown()));

        long id = enqueue("test.latch", new Payload(4));

        assertThat(handled.await(5, TimeUnit.SECONDS)).isTrue();
        awaitState(id, "SUCCEEDED", Duration.ofSeconds(5));
        assertThat(attempts(id)).isEqualTo(1);
    }

    @Test
    void failuresAreRetriedWithGrowingDelaysThenDie() {
        List<Double> delays = Collections.synchronizedList(new ArrayList<>());
        startRunner("failing", TestHandler.of("test.fail", Payload.class, (context, payload) -> {
            throw new IllegalStateException("boom " + context.attempt());
        }));

        long id = enqueue("test.fail", new Payload(5), JobQueue.Options.DEFAULT.withMaxAttempts(4));
        // Record the scheduled delay after each failed attempt (run_at minus the failure time).
        for (int attempt = 1; attempt <= 3; attempt++) {
            int expected = attempt;
            await(Duration.ofSeconds(10), () -> attempts(id) == expected && "PENDING".equals(state(id)));
            delays.add(jdbc.queryForObject(
                    "SELECT extract(epoch FROM run_at - updated_at) FROM jobs WHERE id = ?", Double.class, id));
        }
        awaitState(id, "DEAD", Duration.ofSeconds(10));

        assertThat(delays).allMatch(d -> d >= 0.2).isSorted();
        assertThat(delays.get(1)).isGreaterThan(delays.get(0));
        assertThat(delays.get(2)).isGreaterThan(delays.get(1));
        Map<String, Object> row = jdbc.queryForMap("SELECT attempts, last_error FROM jobs WHERE id = ?", id);
        assertThat(row).containsEntry("attempts", 4).containsEntry("last_error", "IllegalStateException: boom 4");
    }

    @Test
    void permanentFailuresAndUnknownTypesDieAtOnce() {
        startRunner("permanent", TestHandler.of("test.permanent", Payload.class, (context, payload) -> {
            throw new PermanentJobFailure("post 7 no longer exists");
        }));

        long permanent = enqueue("test.permanent", new Payload(6));
        long unknown = enqueue("test.nobody-handles-this", new Payload(7));

        awaitState(permanent, "DEAD", Duration.ofSeconds(5));
        awaitState(unknown, "DEAD", Duration.ofSeconds(5));
        assertThat(attempts(permanent)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT last_error FROM jobs WHERE id = ?", String.class, unknown))
                .isEqualTo("no handler for type test.nobody-handles-this");
    }

    @Test
    void aFailedHandlerRollsBackItsWritesAndSuccessCommitsThem() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS job_test_effects (job_id bigint PRIMARY KEY)");
        jdbc.update("DELETE FROM job_test_effects");
        startRunner("writes", TestHandler.of("test.writes", Payload.class, (context, payload) -> {
            jdbc.update("INSERT INTO job_test_effects VALUES (?) ON CONFLICT DO NOTHING", context.jobId());
            if (context.attempt() == 1) {
                throw new IllegalStateException("fails after writing on the first attempt");
            }
        }));

        long id = enqueue("test.writes", new Payload(8));

        await(Duration.ofSeconds(5), () -> attempts(id) == 1 && "PENDING".equals(state(id)));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM job_test_effects", Integer.class)).isZero();
        awaitState(id, "SUCCEEDED", Duration.ofSeconds(5));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM job_test_effects", Integer.class)).isEqualTo(1);
    }

    @Test
    void anExpiredLeaseIsReclaimedAndTheLateCompletionIsRejected() throws Exception {
        long id = enqueue("test.lease", new Payload(9), JobQueue.Options.DEFAULT.withLease(Duration.ofSeconds(2)));
        JobStore.ClaimedJob first = store.claim(1).getFirst();
        assertThat(first.id()).isEqualTo(id);
        assertThat(store.claim(1)).isEmpty();

        // The lease is checked against the database clock; waiting it out is the scenario.
        Thread.sleep(2_500);
        assertThat(store.releaseExpiredLeases(Duration.ZERO)).isEqualTo(1);
        JobStore.ClaimedJob second = store.claim(1).getFirst();

        assertThat(second.attempts()).isEqualTo(2);
        assertThat(store.succeed(first)).isFalse();
        assertThat(state(id)).isEqualTo("RUNNING");
        assertThat(store.succeed(second)).isTrue();
        assertThat(state(id)).isEqualTo("SUCCEEDED");
    }

    @Test
    void fourWorkersHandleAThousandJobsExactlyOnce() {
        Map<Long, AtomicInteger> handled = new ConcurrentHashMap<>();
        for (int w = 0; w < 4; w++) {
            startRunner("w" + w, TestHandler.of("test.count", Payload.class,
                    (context, payload) -> handled.computeIfAbsent(context.jobId(), k -> new AtomicInteger()).incrementAndGet()));
        }

        List<Long> ids = transactions.execute(status -> IntStream.range(0, 1_000)
                .mapToObj(i -> queue.enqueue("test.count", new Payload(i))).toList());

        await(Duration.ofSeconds(60), () -> jdbc.queryForObject(
                "SELECT count(*) FROM jobs WHERE state = 'SUCCEEDED'", Integer.class) == 1_000);
        assertThat(handled).hasSize(1_000).containsOnlyKeys(ids);
        assertThat(handled.values()).allMatch(count -> count.get() == 1);
    }

    @Test
    void shutdownLetsTheJobInFlightFinishAndClaimsNothingNew() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        JobRunner runner = startRunner("shutdown", TestHandler.of("test.slow", Payload.class, (context, payload) -> {
            started.countDown();
            release.await();
        }));
        long inFlight = enqueue("test.slow", new Payload(10));
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        Thread stopping = Thread.ofVirtual().start(runner::stop);
        await(Duration.ofSeconds(5), () -> !runner.isRunning());
        long later = enqueue("test.slow", new Payload(11));
        release.countDown();
        stopping.join(Duration.ofSeconds(10));

        assertThat(state(inFlight)).isEqualTo("SUCCEEDED");
        assertThat(state(later)).isEqualTo("PENDING");
        assertThat(attempts(later)).isZero();
    }
}
