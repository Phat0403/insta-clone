package dev.instaclone.worker.likes;

import dev.instaclone.common.likes.LikeCounterBuffer;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Applies buffered like-count changes to {@code posts.like_count} and repairs drift.
 *
 * <ul>
 * <li><b>Flush</b> (every 5 s): swap the pending hash, apply every delta in one statement, delete
 * the swapped hash, all inside one transaction that holds an advisory lock, so two workers never
 * apply the same deltas. The hash is deleted before the commit: a failed commit then loses those
 * deltas (repaired by reconciliation) rather than applying them twice.</li>
 * <li><b>Incremental reconciliation</b> (every 10 min): posts changed between 20 and 1 minute ago
 * with nothing pending are recounted from {@code post_likes}.</li>
 * <li><b>Full reconciliation</b>: every post recounted in id batches, once after start and whenever
 * a flush finds that Valkey lost its data ({@code likes:epoch} missing).</li>
 * </ul>
 */
@Component
public class LikeCounters {

    private static final Logger log = LoggerFactory.getLogger(LikeCounters.class);

    /** Advisory lock shared by flush and reconciliation ("likes"). */
    static final long LOCK = 0x6C696B6573L;
    static final Duration RECENT_FROM = Duration.ofMinutes(20);
    static final Duration RECENT_TO = Duration.ofMinutes(1);
    static final int FULL_BATCH = 5_000;
    private static final int UPDATE_CHUNK = 5_000;
    private static final int RECOUNT_CHUNK = 1_000;

    private final JdbcClient jdbc;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactions;
    private final LikeCounterBuffer buffer;
    private final Clock clock;
    private final ObservationRegistry observations;
    private final TaskScheduler scheduler;
    private final LikeCounterProperties properties;
    private final Counter incrementalCorrections;
    private final Counter fullCorrections;
    private final AtomicLong pendingPosts = new AtomicLong();
    private final AtomicReference<Instant> lastFlush;

    public LikeCounters(JdbcClient jdbc, JdbcTemplate jdbcTemplate, TransactionTemplate transactions,
            LikeCounterBuffer buffer, Clock clock, ObservationRegistry observations, @Lazy TaskScheduler scheduler,
            LikeCounterProperties properties, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.jdbcTemplate = jdbcTemplate;
        this.transactions = transactions;
        this.buffer = buffer;
        this.clock = clock;
        this.observations = observations;
        this.scheduler = scheduler;
        this.properties = properties;
        this.lastFlush = new AtomicReference<>(clock.instant());
        this.incrementalCorrections = Counter.builder("likes.reconciled").tag("mode", "incremental")
                .description("Like counts corrected from post_likes").register(meters);
        this.fullCorrections = Counter.builder("likes.reconciled").tag("mode", "full")
                .description("Like counts corrected from post_likes").register(meters);
        Gauge.builder("likes.pending_posts", pendingPosts, AtomicLong::get)
                .description("Posts with a buffered like-count change").register(meters);
        Gauge.builder("likes.flush_age", lastFlush, last -> Duration.between(last.get(), clock.instant()).toMillis() / 1000.0)
                .baseUnit("seconds").description("Time since the last successful flush").register(meters);
    }

    @Scheduled(fixedDelayString = "${app.likes.flush-interval:5s}", initialDelayString = "${app.likes.flush-interval:5s}")
    public void scheduledFlush() {
        try {
            flush();
        } catch (RuntimeException e) {
            log.warn("like count flush failed, retrying next interval: {}", e.toString());
        }
    }

    @Scheduled(fixedDelayString = "${app.likes.reconcile-interval:10m}",
            initialDelayString = "${app.likes.reconcile-interval:10m}")
    public void scheduledReconcile() {
        reconcileRecent();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void scheduleStartupReconcile() {
        scheduler.schedule(this::reconcileAll, clock.instant().plus(properties.startupReconcileDelay()));
    }

    /**
     * One flush: returns how many posts got a delta, or -1 when another worker holds the lock.
     * A flush that finds the buffer's epoch missing drops what is left and recounts every post.
     */
    public int flush() {
        Observation observation = Observation.createNotStarted("likes.flush", observations);
        Flush result = observation.observe(() -> transactions.execute(status -> {
            if (!tryLock()) {
                return new Flush(-1, false);
            }
            if (buffer.renewEpochIfMissing()) {
                buffer.dropPendingAndFlushing();
                return new Flush(0, true);
            }
            Map<Long, Long> deltas = buffer.takeForFlush();
            apply(deltas);
            buffer.dropFlushing();
            return new Flush(deltas.size(), false);
        }));
        if (result.applied() >= 0) {
            lastFlush.set(clock.instant());
            pendingPosts.set(buffer.pendingPosts());
            observation.highCardinalityKeyValue("likes.posts", Integer.toString(result.applied()));
        }
        if (result.lossDetected()) {
            log.warn("like buffer lost its data: recounting every post");
            reconcileAll();
        }
        return result.applied();
    }

    /** Recounts posts changed between 20 and 1 minute ago that have nothing pending; returns corrections. */
    public int reconcileRecent() {
        Instant now = clock.instant();
        return Observation.createNotStarted("likes.reconcile", observations)
                .lowCardinalityKeyValue("mode", "incremental")
                .observe(() -> {
                    List<Long> touched = new ArrayList<>(buffer.touchedBetween(
                            now.minus(RECENT_FROM).toEpochMilli(), now.minus(RECENT_TO).toEpochMilli()));
                    touched.removeAll(buffer.pendingAmong(touched));
                    int corrected = 0;
                    for (int from = 0; from < touched.size(); from += RECOUNT_CHUNK) {
                        List<Long> chunk = touched.subList(from, Math.min(touched.size(), from + RECOUNT_CHUNK));
                        corrected += transactions.execute(status -> {
                            lock();
                            return recount(chunk);
                        });
                    }
                    buffer.forgetTouchedBefore(now.minus(RECENT_FROM).toEpochMilli());
                    incrementalCorrections.increment(corrected);
                    return corrected;
                });
    }

    /** Recounts every post in id order, one locked transaction per batch; returns corrections. */
    public int reconcileAll() {
        return Observation.createNotStarted("likes.reconcile", observations)
                .lowCardinalityKeyValue("mode", "full")
                .observe(() -> {
                    int corrected = 0;
                    long after = Long.MIN_VALUE;
                    while (true) {
                        long from = after;
                        Batch batch = transactions.execute(status -> {
                            lock();
                            return jdbc.sql("""
                                    WITH batch AS (SELECT id FROM posts WHERE id > :after ORDER BY id LIMIT :size),
                                    fixed AS (
                                        UPDATE posts p SET like_count = c.actual
                                        FROM (SELECT b.id, (SELECT count(*) FROM post_likes l WHERE l.post_id = b.id) AS actual
                                              FROM batch b) c
                                        WHERE p.id = c.id AND p.like_count <> c.actual
                                        RETURNING p.id)
                                    SELECT (SELECT max(id) FROM batch) AS last, (SELECT count(*) FROM fixed) AS corrected""")
                                    .param("after", from)
                                    .param("size", FULL_BATCH)
                                    .query((rs, i) -> new Batch((Long) rs.getObject("last"), rs.getInt("corrected")))
                                    .single();
                        });
                        corrected += batch.corrected();
                        if (batch.last() == null) {
                            break;
                        }
                        after = batch.last();
                    }
                    fullCorrections.increment(corrected);
                    if (corrected > 0) {
                        log.warn("full like recount corrected {} posts", corrected);
                    }
                    return corrected;
                });
    }

    /** Never below zero: a delta applied twice is repaired by reconciliation, not by a failing flush. */
    private void apply(Map<Long, Long> deltas) {
        List<Map.Entry<Long, Long>> changes = deltas.entrySet().stream().filter(e -> e.getValue() != 0).toList();
        for (int from = 0; from < changes.size(); from += UPDATE_CHUNK) {
            List<Map.Entry<Long, Long>> chunk = changes.subList(from, Math.min(changes.size(), from + UPDATE_CHUNK));
            String values = String.join(", ", java.util.Collections.nCopies(chunk.size(), "(?::bigint, ?::bigint)"));
            Object[] args = new Object[chunk.size() * 2];
            for (int i = 0; i < chunk.size(); i++) {
                args[2 * i] = chunk.get(i).getKey();
                args[2 * i + 1] = chunk.get(i).getValue();
            }
            jdbcTemplate.update("""
                    UPDATE posts p SET like_count = GREATEST(p.like_count + d.delta, 0)
                    FROM (VALUES %s) AS d(id, delta)
                    WHERE p.id = d.id""".formatted(values), args);
        }
    }

    private int recount(List<Long> postIds) {
        return jdbc.sql("""
                UPDATE posts p SET like_count = c.actual
                FROM (SELECT id, (SELECT count(*) FROM post_likes l WHERE l.post_id = posts.id) AS actual
                      FROM posts WHERE id IN (:ids)) c
                WHERE p.id = c.id AND p.like_count <> c.actual""")
                .param("ids", postIds)
                .update();
    }

    private boolean tryLock() {
        return jdbc.sql("SELECT pg_try_advisory_xact_lock(:key)").param("key", LOCK).query(Boolean.class).single();
    }

    private void lock() {
        jdbc.sql("SELECT pg_advisory_xact_lock(:key)").param("key", LOCK).query((rs, i) -> 1).single();
    }

    private record Flush(int applied, boolean lossDetected) {
    }

    private record Batch(Long last, int corrected) {
    }
}
