package dev.instaclone.worker.likes;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.id.IdGenerator;
import dev.instaclone.common.likes.LikeCounterBuffer;
import dev.instaclone.worker.jobs.JobsIntegrationTest;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Flushing buffered like counts and repairing them from post_likes. */
class LikeCountersIT extends JobsIntegrationTest {

    @Autowired
    LikeCounters counters;

    @Autowired
    LikeCounterBuffer buffer;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    IdGenerator ids;

    @Autowired
    Clock clock;

    @Autowired
    InMemorySpanExporter spans;

    @Autowired
    SdkTracerProvider tracerProvider;

    @BeforeEach
    void emptyBuffer() {
        redis.delete(List.of(LikeCounterBuffer.PENDING, LikeCounterBuffer.FLUSHING, LikeCounterBuffer.TOUCHED));
        // An existing epoch: no test but the loss test should trigger a full recount.
        buffer.renewEpochIfMissing();
    }

    @Test
    void aBurstOfFiveHundredLikesConvergesExactlyWithinOneFlush() throws Exception {
        long post = insertPost(0);
        List<Long> fans = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            fans.add(insertUser());
        }
        jdbc.batchUpdate("INSERT INTO post_likes (post_id, user_id, created_at) VALUES (?, ?, now())",
                fans.stream().map(fan -> new Object[] {post, fan}).toList());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 500; i++) {
                executor.submit(() -> buffer.record(post, 1, clock.millis()));
            }
        }

        long started = System.nanoTime();
        assertThat(counters.flush()).isEqualTo(1);

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
        assertThat(storedCount(post)).isEqualTo(500);
        assertThat(buffer.pending(post)).isZero();
        assertThat(meters.get("likes.pending_posts").gauge().value()).isZero();
        assertThat(meters.get("likes.flush_age").gauge().value()).isLessThan(5);
    }

    @Test
    void aSecondWorkerDoesNotFlushWhileTheFirstHoldsTheLock() throws Exception {
        long post = insertPost(0);
        buffer.record(post, 1, clock.millis());
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var holder = executor.submit(() -> transactions.executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT pg_advisory_xact_lock(?)", Object.class, LikeCounters.LOCK);
                locked.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

            assertThat(counters.flush()).isEqualTo(-1);
            assertThat(buffer.pending(post)).isEqualTo(1);

            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        }
        assertThat(counters.flush()).isEqualTo(1);
        assertThat(storedCount(post)).isEqualTo(1);
    }

    @Test
    void aLeftoverFromAnInterruptedFlushIsAppliedFirst() {
        long post = insertPost(0);
        redis.opsForHash().put(LikeCounterBuffer.FLUSHING, Long.toString(post), "2");
        buffer.record(post, 1, clock.millis());

        counters.flush();
        assertThat(storedCount(post)).isEqualTo(2);
        counters.flush();
        assertThat(storedCount(post)).isEqualTo(3);
    }

    @Test
    void recentlyLikedPostsWithDriftAreRecountedUnlessAChangeIsPending() {
        long doubled = insertPost(3);
        long waiting = insertPost(3);
        jdbc.update("UPDATE posts SET like_count = 6 WHERE id IN (?, ?)", doubled, waiting);
        long fiveMinutesAgo = clock.millis() - Duration.ofMinutes(5).toMillis();
        redis.opsForZSet().add(LikeCounterBuffer.TOUCHED, Long.toString(doubled), fiveMinutesAgo);
        redis.opsForZSet().add(LikeCounterBuffer.TOUCHED, Long.toString(waiting), fiveMinutesAgo);
        redis.opsForHash().put(LikeCounterBuffer.PENDING, Long.toString(waiting), "1");
        double corrections = meters.counter("likes.reconciled", "mode", "incremental").count();
        resetSpans();

        assertThat(counters.reconcileRecent()).isEqualTo(1);

        assertThat(storedCount(doubled)).isEqualTo(3);
        assertThat(storedCount(waiting)).isEqualTo(6);
        assertThat(meters.counter("likes.reconciled", "mode", "incremental").count() - corrections).isEqualTo(1);
        assertThat(finishedSpans()).filteredOn(span -> span.getName().equals("likes.reconcile")).hasSize(1);
    }

    @Test
    void lostBufferedChangesAreRecountedOnTheNextFlush() {
        long three = insertPost(3);
        long five = insertPost(5);
        jdbc.update("UPDATE posts SET like_count = 0 WHERE id IN (?, ?)", three, five);
        buffer.record(three, 3, clock.millis());
        buffer.record(five, 5, clock.millis());
        double corrections = meters.counter("likes.reconciled", "mode", "full").count();
        resetSpans();

        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
        assertThat(counters.flush()).isZero();

        assertThat(storedCount(three)).isEqualTo(3);
        assertThat(storedCount(five)).isEqualTo(5);
        assertThat(meters.counter("likes.reconciled", "mode", "full").count() - corrections).isGreaterThanOrEqualTo(2);
        assertThat(finishedSpans()).extracting(SpanData::getName).contains("likes.flush", "likes.reconcile");
        assertThat(redis.hasKey(LikeCounterBuffer.EPOCH)).isTrue();
    }

    /** Exports what earlier tests still have in the batch processor first, so it is not counted here. */
    private void resetSpans() {
        tracerProvider.forceFlush().join(5, TimeUnit.SECONDS);
        spans.reset();
    }

    private List<SpanData> finishedSpans() {
        tracerProvider.forceFlush().join(5, TimeUnit.SECONDS);
        return spans.getFinishedSpanItems();
    }

    private long storedCount(long postId) {
        return jdbc.queryForObject("SELECT like_count FROM posts WHERE id = ?", Long.class, postId);
    }

    private long insertUser() {
        long id = ids.next();
        jdbc.update("INSERT INTO users (id, username, email, password_hash, created_at, updated_at) "
                + "VALUES (?, ?, ?, 'x', now(), now())", id, "l" + id, "l" + id + "@example.com");
        return id;
    }

    /** A published post with {@code likes} like rows and a matching stored count. */
    private long insertPost(int likes) {
        long author = insertUser();
        long id = ids.next();
        jdbc.update("INSERT INTO posts (id, author_id, caption, created_at, like_count) VALUES (?, ?, '', now(), ?)",
                id, author, likes);
        jdbc.update("UPDATE users SET post_count = post_count + 1 WHERE id = ?", author);
        for (int i = 0; i < likes; i++) {
            jdbc.update("INSERT INTO post_likes (post_id, user_id, created_at) VALUES (?, ?, now())", id, insertUser());
        }
        return id;
    }
}
