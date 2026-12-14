package dev.instaclone.worker.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.jobs.JobQueue;
import dev.instaclone.common.jobs.TraceContexts;
import dev.instaclone.common.test.SharedMinio;
import dev.instaclone.common.test.SharedPostgres;
import dev.instaclone.common.test.SharedValkey;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Base for job queue tests: one shared context (the background runner is off in all worker
 * tests), short timings, an in-memory span exporter, and runners started per test with exactly
 * the handlers the test needs.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.flyway.enabled=true",
        "spring.flyway.locations=filesystem:../api/src/main/resources/db/migration",
        "app.jobs.poll-interval=100ms",
        "app.jobs.retry-base=200ms",
        "app.jobs.retry-cap=2s",
        "app.jobs.shutdown-grace=5s",
        // Driven by hand in tests.
        "app.jobs.sweep-interval=1h",
        "app.jobs.metrics-interval=1h",
        "app.feed.reclassify-interval=1h",
        "app.likes.flush-interval=1h",
        "app.likes.reconcile-interval=1h",
        "app.likes.startup-reconcile-delay=1h"})
@ImportTestcontainers({SharedPostgres.class, SharedValkey.class})
@Import(JobsIntegrationTest.Spans.class)
public abstract class JobsIntegrationTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class Spans {
        @Bean
        InMemorySpanExporter inMemorySpanExporter() {
            return InMemorySpanExporter.create();
        }
    }

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry registry) {
        SharedMinio.register(registry);
    }

    @Autowired
    protected JobStore store;

    @Autowired
    protected JobQueue queue;

    @Autowired
    protected JobsProperties properties;

    @Autowired
    protected TransactionTemplate transactions;

    @Autowired
    protected TraceContexts traces;

    @Autowired
    protected Tracer tracer;

    @Autowired
    protected MeterRegistry meters;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected JobMaintenance maintenance;

    private final List<JobRunner> runners = new ArrayList<>();

    @BeforeEach
    void emptyQueue() {
        jdbc.update("DELETE FROM jobs");
    }

    @AfterEach
    void stopRunners() {
        runners.forEach(JobRunner::stop);
        runners.clear();
    }

    protected JobRunner startRunner(String name, JobHandler<?>... handlers) {
        JobRunner runner = new JobRunner(name, store, List.of(handlers), properties, transactions, traces, tracer,
                meters);
        runner.start();
        runners.add(runner);
        return runner;
    }

    protected long enqueue(String type, Object payload) {
        return enqueue(type, payload, JobQueue.Options.DEFAULT);
    }

    protected long enqueue(String type, Object payload, JobQueue.Options options) {
        return transactions.execute(status -> queue.enqueue(type, payload, options));
    }

    protected String state(long jobId) {
        return jdbc.queryForObject("SELECT state FROM jobs WHERE id = ?", String.class, jobId);
    }

    protected int attempts(long jobId) {
        return jdbc.queryForObject("SELECT attempts FROM jobs WHERE id = ?", Integer.class, jobId);
    }

    /**
     * Waits for work on other threads (runners, the database) by polling with a deadline; the
     * runners themselves wait on real time (poll interval, backoff), so a fake clock cannot help.
     */
    protected static void await(Duration timeout, BooleanSupplier condition) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("condition not met within %s", timeout).isLessThan(deadline);
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    protected void awaitState(long jobId, String state, Duration timeout) {
        await(timeout, () -> state.equals(state(jobId)));
    }

    /** A handler built from a lambda, for tests. */
    record TestHandler<P>(String type, Class<P> payloadType, Body<P> body, boolean transactional)
            implements JobHandler<P> {

        interface Body<P> {
            void run(JobContext context, P payload) throws Exception;
        }

        static <P> TestHandler<P> of(String type, Class<P> payloadType, Body<P> body) {
            return new TestHandler<>(type, payloadType, body, true);
        }

        @Override
        public void handle(JobContext context, P payload) throws Exception {
            body.run(context, payload);
        }
    }

    record Payload(long value) {
    }
}
