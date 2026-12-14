package dev.instaclone.worker.media;

import dev.instaclone.common.storage.MediaKeys;
import dev.instaclone.common.storage.StorageProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;

/**
 * Deletes media nobody uses: never attached, or released (avatar replaced, post deleted), for
 * longer than the grace period. Objects are deleted first, then rows, with the predicate checked
 * again so an item attached in between is kept. Overlapping runs are harmless.
 */
@Component
public class MediaCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(MediaCleanupJob.class);
    static final int BATCH_SIZE = 500;
    static final Duration GRACE = Duration.ofHours(24);

    private final JdbcClient jdbc;
    private final S3Client s3;
    private final StorageProperties storage;
    private final Clock clock;
    private final Counter deleted;

    public MediaCleanupJob(JdbcClient jdbc, S3Client s3, StorageProperties storage, Clock clock, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.s3 = s3;
        this.storage = storage;
        this.clock = clock;
        this.deleted = Counter.builder("media.cleanup.deleted")
                .description("Unattached media items deleted from storage and database")
                .register(meters);
    }

    @Scheduled(cron = "${app.jobs.media-cleanup.cron:0 15 * * * *}", zone = "UTC")
    public void run() {
        log.info("media cleanup deleted={}", purge());
    }

    /** Returns the number of media items deleted. */
    public int purge() {
        Timestamp cutoff = Timestamp.from(clock.instant().minus(GRACE));
        int total = 0;
        List<Orphan> batch;
        do {
            batch = jdbc.sql("""
                    SELECT id, object_key FROM media
                    WHERE attached_at IS NULL AND coalesce(detached_at, created_at) < :cutoff
                    ORDER BY coalesce(detached_at, created_at)
                    LIMIT :batch""")
                    .param("cutoff", cutoff)
                    .param("batch", BATCH_SIZE)
                    .query((rs, i) -> new Orphan(rs.getLong("id"), rs.getString("object_key")))
                    .list();
            if (batch.isEmpty()) {
                break;
            }
            // Deleting a missing object is not an error in S3, so a retry after a crash is fine.
            // Shared pool images (synthetic data) stay: other rows still point at them.
            List<ObjectIdentifier> objects = batch.stream()
                    .filter(o -> !MediaKeys.isShared(o.objectKey()))
                    .map(o -> ObjectIdentifier.builder().key(o.objectKey()).build())
                    .toList();
            if (!objects.isEmpty()) {
                s3.deleteObjects(request -> request.bucket(storage.bucket()).delete(d -> d.objects(objects).quiet(true)));
            }
            int rows = jdbc.sql("""
                    DELETE FROM media
                    WHERE id IN (:ids) AND attached_at IS NULL AND coalesce(detached_at, created_at) < :cutoff""")
                    .param("ids", batch.stream().map(Orphan::id).toList())
                    .param("cutoff", cutoff)
                    .update();
            deleted.increment(rows);
            total += rows;
        } while (batch.size() == BATCH_SIZE);
        return total;
    }

    private record Orphan(long id, String objectKey) {
    }
}
