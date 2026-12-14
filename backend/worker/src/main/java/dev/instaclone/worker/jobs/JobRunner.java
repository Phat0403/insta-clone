package dev.instaclone.worker.jobs;

import dev.instaclone.common.jobs.TraceContexts;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Polls for ready jobs and runs their handlers on virtual threads, at most {@code concurrency}
 * at once. A full batch polls again at once; otherwise it sleeps {@code pollInterval}. On
 * shutdown it stops claiming and lets in-flight handlers finish within the grace period; anything
 * still running is recovered later through lease expiry.
 */
public class JobRunner implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(JobRunner.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String name;
    private final JobStore store;
    private final Map<String, JobHandler<?>> handlers;
    private final JobsProperties properties;
    private final TransactionTemplate transactions;
    private final TraceContexts traces;
    private final Tracer tracer;
    private final MeterRegistry meters;
    private final Semaphore permits;
    private volatile boolean running;
    private Thread poller;
    private ExecutorService executor;

    public JobRunner(String name, JobStore store, List<JobHandler<?>> handlers, JobsProperties properties,
            TransactionTemplate transactions, TraceContexts traces, Tracer tracer, MeterRegistry meters) {
        this.name = name;
        this.store = store;
        this.handlers = handlers.stream().collect(Collectors.toMap(JobHandler::type, Function.identity()));
        this.properties = properties;
        this.transactions = transactions;
        this.traces = traces;
        this.tracer = tracer;
        this.meters = meters;
        this.permits = new Semaphore(properties.concurrency());
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        running = true;
        executor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name(name + "-job-", 0).factory());
        poller = Thread.ofPlatform().name(name + "-poller").daemon().start(this::poll);
    }

    @Override
    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;
        poller.interrupt();
        executor.shutdown();
        try {
            poller.join(properties.shutdownGrace().toMillis());
            if (!executor.awaitTermination(properties.shutdownGrace().toMillis(), TimeUnit.MILLISECONDS)) {
                log.warn("{}: jobs still running after the {} grace period; their leases will expire", name,
                        properties.shutdownGrace());
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** Stop before the datasource and other infrastructure beans. */
    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 100;
    }

    private void poll() {
        while (running) {
            try {
                int capacity = Math.min(properties.batchSize(), permits.availablePermits());
                if (capacity == 0) {
                    permits.acquire();
                    permits.release();
                    continue;
                }
                List<JobStore.ClaimedJob> claimed = store.claim(capacity);
                for (JobStore.ClaimedJob job : claimed) {
                    permits.acquire();
                    executor.submit(() -> {
                        try {
                            execute(job);
                        } finally {
                            permits.release();
                        }
                    });
                }
                if (claimed.size() < properties.batchSize()) {
                    Thread.sleep(properties.pollInterval().toMillis());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                // Database briefly unavailable: back off and try again.
                log.warn("{}: polling failed: {}", name, e.toString());
                sleepQuietly(properties.pollInterval());
            }
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void execute(JobStore.ClaimedJob job) {
        Span span = traces.startChild("job " + job.type(), Span.Kind.CONSUMER, job.traceparent(), job.tracestate())
                .tag("job.id", Long.toString(job.id()))
                .tag("job.type", job.type())
                .tag("job.attempt", Long.toString(job.attempts()));
        Timer.Sample sample = Timer.start(meters);
        String outcome;
        try (Tracer.SpanInScope scope = tracer.withSpan(span)) {
            JobHandler handler = handlers.get(job.type());
            if (handler == null) {
                store.dead(job, "no handler for type " + job.type());
                outcome = "dead";
            } else {
                outcome = run(handler, job);
            }
        } catch (RuntimeException e) {
            span.error(e);
            log.error("{}: job {} ({}) could not be recorded: {}", name, job.id(), job.type(), e.toString());
            outcome = "failure";
        } finally {
            span.end();
        }
        sample.stop(Timer.builder("jobs.duration").tag("type", job.type()).register(meters));
        Counter.builder("jobs.executions").tag("type", job.type()).tag("outcome", outcome).register(meters).increment();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private String run(JobHandler handler, JobStore.ClaimedJob job) {
        JobContext context = new JobContext(job.id(), job.type(), job.attempts(), job.maxAttempts());
        try {
            Object payload = JSON.readValue(job.payload(), handler.payloadType());
            if (handler.transactional()) {
                // Handler writes and completion commit together; a lost lease rolls the writes back.
                transactions.executeWithoutResult(status -> {
                    try {
                        handler.handle(context, payload);
                    } catch (RuntimeException e) {
                        throw e;
                    } catch (Exception e) {
                        throw new HandlerException(e);
                    }
                    if (!store.succeed(job)) {
                        status.setRollbackOnly();
                        log.warn("{}: lease on job {} was lost; its result is discarded", name, job.id());
                    }
                });
            } else {
                handler.handle(context, payload);
                if (!store.succeed(job)) {
                    log.warn("{}: lease on job {} was lost; another worker owns it now", name, job.id());
                }
            }
            return "success";
        } catch (Exception e) {
            Throwable cause = e instanceof HandlerException ? e.getCause() : e;
            String error = cause.getClass().getSimpleName() + ": " + cause.getMessage();
            if (cause instanceof PermanentJobFailure || context.isLastAttempt()) {
                store.dead(job, error);
                log.warn("{}: job {} ({}) is dead after attempt {}: {}", name, job.id(), job.type(), job.attempts(), error);
                return "dead";
            }
            store.retry(job, backoff(job.attempts()), error);
            log.info("{}: job {} ({}) failed attempt {}, retrying: {}", name, job.id(), job.type(), job.attempts(), error);
            return "failure";
        }
    }

    /** base * 2^(attempt-1), capped, times 1 + U[0, 0.25): never below base, growing until the cap. */
    Duration backoff(int attempt) {
        long base = properties.retryBase().toMillis();
        long capped = Math.min(properties.retryCap().toMillis(), base << Math.min(30, attempt - 1));
        return Duration.ofMillis((long) (capped * (1 + ThreadLocalRandom.current().nextDouble(0.25))));
    }

    private static void sleepQuietly(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Carries a checked handler exception through the transaction callback. */
    private static final class HandlerException extends RuntimeException {
        HandlerException(Exception cause) {
            super(cause);
        }
    }
}
