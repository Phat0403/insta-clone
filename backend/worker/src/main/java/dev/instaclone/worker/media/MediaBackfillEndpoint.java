package dev.instaclone.worker.media;

import dev.instaclone.common.jobs.JobQueue;
import dev.instaclone.common.media.MediaJobs;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Operator endpoint ({@code /actuator/mediabackfill}, worker management port only) that processes
 * images from before the pipeline existed. POST starts a run in the background: published posts
 * with unprocessed media, oldest first, get a {@code post.process-media} job each, in batches with
 * a pause between them. The posts stay PUBLISHED throughout (processing only adds outputs). GET
 * reports progress and how many media rows are still unprocessed.
 */
@Component
@Endpoint(id = "mediabackfill")
public class MediaBackfillEndpoint {

    private static final Logger log = LoggerFactory.getLogger(MediaBackfillEndpoint.class);

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final JobQueue jobs;
    private final MediaProcessingProperties properties;
    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicLong enqueued = new AtomicLong();

    public MediaBackfillEndpoint(JdbcClient jdbc, TransactionTemplate transactions, JobQueue jobs,
            MediaProcessingProperties properties) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.jobs = jobs;
        this.properties = properties;
    }

    @ReadOperation
    public Map<String, Object> status() {
        long unprocessed = jdbc.sql("SELECT count(*) FROM media WHERE processing_state = 'UNPROCESSED' AND attached_at IS NOT NULL")
                .query(Long.class)
                .single();
        return Map.of("running", running.get(), "enqueuedThisRun", enqueued.get(), "unprocessedMedia", unprocessed);
    }

    @WriteOperation
    public Map<String, Object> start() {
        if (!running.compareAndSet(false, true)) {
            return Map.of("started", false, "reason", "a backfill is already running");
        }
        enqueued.set(0);
        Thread.ofVirtual().name("media-backfill").start(() -> {
            try {
                run();
            } catch (RuntimeException e) {
                log.error("media backfill stopped after {} posts", enqueued.get(), e);
            } finally {
                running.set(false);
            }
        });
        return Map.of("started", true);
    }

    /** Runs to the end on the calling thread. */
    void run() {
        long after = Long.MIN_VALUE;
        Duration pause = properties.backfillPause();
        while (true) {
            List<Long> posts = nextBatch(after);
            if (posts.isEmpty()) {
                break;
            }
            transactions.executeWithoutResult(status -> posts.forEach(postId -> jobs.enqueue(
                    MediaJobs.PROCESS_POST_MEDIA, new MediaJobs.ProcessPostMedia(postId), MediaJobs.PROCESS_OPTIONS)));
            enqueued.addAndGet(posts.size());
            after = posts.getLast();
            if (posts.size() < properties.backfillBatchSize()) {
                break;
            }
            sleep(pause);
        }
        log.info("media backfill enqueued {} posts", enqueued.get());
    }

    private List<Long> nextBatch(long after) {
        return jdbc.sql("""
                SELECT p.id FROM posts p
                WHERE p.status = 'PUBLISHED' AND p.id > :after
                  AND EXISTS (SELECT 1 FROM post_media pm JOIN media m ON m.id = pm.media_id
                              WHERE pm.post_id = p.id AND m.processing_state = 'UNPROCESSED')
                ORDER BY p.id
                LIMIT :batch""")
                .param("after", after)
                .param("batch", properties.backfillBatchSize())
                .query(Long.class)
                .list();
    }

    private static void sleep(Duration pause) {
        if (pause.isZero()) {
            return;
        }
        try {
            Thread.sleep(pause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Backfill interrupted", e);
        }
    }
}
