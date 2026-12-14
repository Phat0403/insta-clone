package dev.instaclone.worker.media;

import dev.instaclone.common.jobs.JobQueue;
import dev.instaclone.common.media.MediaJobs;
import dev.instaclone.common.media.PostPublisher;
import dev.instaclone.common.storage.MediaKeys;
import dev.instaclone.worker.jobs.JobContext;
import dev.instaclone.worker.jobs.JobHandler;
import dev.instaclone.worker.media.processing.ImagePipeline;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code post.process-media}: processes a post's images one after the other, then publishes it.
 * Image work happens outside any transaction; each result is recorded in its own short one.
 *
 * <ul>
 * <li>An image that can never be processed (type, size, broken) is REJECTED and the post FAILED
 * with the reason: a final outcome, so the job succeeds.</li>
 * <li>Any other error is retried; on the last attempt the post becomes FAILED before the job goes
 * dead, so it never stays PROCESSING forever.</li>
 * <li>Publishing is conditional on PROCESSING ({@link PostPublisher}): a repeated job, a deleted
 * post or a backfilled (already PUBLISHED) post never triggers {@code post.published} again.</li>
 * <li>A post deleted meanwhile publishes nothing, and outputs only it used are cleaned up.</li>
 * </ul>
 */
@Component
public class ProcessPostMediaHandler implements JobHandler<MediaJobs.ProcessPostMedia> {

    private static final Logger log = LoggerFactory.getLogger(ProcessPostMediaHandler.class);
    static final String UNAVAILABLE = "Processing is not available right now. Delete the post and try again later.";

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final MediaProcessor processor;
    private final PostPublisher publisher;
    private final JobQueue jobs;

    public ProcessPostMediaHandler(JdbcClient jdbc, TransactionTemplate transactions, MediaProcessor processor,
            PostPublisher publisher, JobQueue jobs) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.processor = processor;
        this.publisher = publisher;
        this.jobs = jobs;
    }

    @Override
    public String type() {
        return MediaJobs.PROCESS_POST_MEDIA;
    }

    @Override
    public Class<MediaJobs.ProcessPostMedia> payloadType() {
        return MediaJobs.ProcessPostMedia.class;
    }

    @Override
    public boolean transactional() {
        return false;
    }

    @Override
    public void handle(JobContext context, MediaJobs.ProcessPostMedia payload) throws Exception {
        try {
            process(payload.postId());
        } catch (Exception e) {
            if (context.isLastAttempt()) {
                transactions.executeWithoutResult(status -> publisher.fail(payload.postId(), UNAVAILABLE));
            }
            throw e;
        }
    }

    private void process(long postId) throws Exception {
        Optional<String> status = postStatus(postId);
        if (status.isEmpty() || status.get().equals("FAILED")) {
            return;
        }
        for (MediaProcessor.Media media : unprocessedMedia(postId)) {
            MediaProcessor.Processed processed;
            try {
                processed = processor.process(media);
            } catch (ImagePipeline.Rejected rejected) {
                reject(postId, media, rejected);
                return;
            } catch (MediaStorage.OriginalMissing missing) {
                if (postStatus(postId).isEmpty()) {
                    return;
                }
                reject(postId, media, new ImagePipeline.Rejected(ImagePipeline.Reason.UNREADABLE, missing.getMessage()));
                return;
            }
            if (!record(media, processed)) {
                // The media row is gone: the post was deleted while this image was processed.
                transactions.executeWithoutResult(s -> jobs.enqueue(MediaJobs.CLEANUP,
                        new MediaJobs.Cleanup(List.of(), List.of(processed.sha256Hex()))));
                return;
            }
        }
        transactions.executeWithoutResult(s -> {
            if (publisher.publish(postId)) {
                log.info("post {} published", postId);
            }
        });
    }

    private Optional<String> postStatus(long postId) {
        return jdbc.sql("SELECT status FROM posts WHERE id = :id").param("id", postId).query(String.class).optional();
    }

    private List<MediaProcessor.Media> unprocessedMedia(long postId) {
        return jdbc.sql("""
                SELECT m.id, m.object_key, m.original_bucket
                FROM post_media pm JOIN media m ON m.id = pm.media_id
                WHERE pm.post_id = :post AND m.processing_state = 'UNPROCESSED'
                ORDER BY pm.position""")
                .param("post", postId)
                .query((rs, i) -> new MediaProcessor.Media(rs.getLong("id"), rs.getString("object_key"),
                        rs.getString("original_bucket")))
                .list();
    }

    /**
     * Stores the result and schedules deleting the original, which nothing needs any more. False
     * when the media row no longer exists.
     */
    private boolean record(MediaProcessor.Media media, MediaProcessor.Processed processed) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            int updated = jdbc.sql("""
                    UPDATE media SET processing_state = 'PROCESSED', rejection_reason = NULL,
                           content_sha256 = decode(:sha, 'hex'), width = :width, height = :height,
                           blurhash = :blurhash, variants = CAST(:variants AS jsonb)
                    WHERE id = :id AND processing_state = 'UNPROCESSED'""")
                    .param("sha", processed.sha256Hex())
                    .param("width", processed.width())
                    .param("height", processed.height())
                    .param("blurhash", processed.blurhash())
                    .param("variants", processed.variantsJson())
                    .param("id", media.id())
                    .update();
            if (updated == 1 && !MediaKeys.isShared(media.objectKey())) {
                jobs.enqueue(MediaJobs.CLEANUP, new MediaJobs.Cleanup(
                        List.of(new MediaJobs.StoredObject(media.location(), media.objectKey())), List.of()));
            }
            return updated == 1;
        }));
    }

    /** Already published posts (backfill) stay published and keep serving the original. */
    private void reject(long postId, MediaProcessor.Media media, ImagePipeline.Rejected rejected) {
        log.info("post {} media {} rejected: {}", postId, media.id(), rejected.getMessage());
        transactions.executeWithoutResult(status -> {
            jdbc.sql("UPDATE media SET processing_state = 'REJECTED', rejection_reason = :reason WHERE id = :id")
                    .param("reason", rejected.reason.message)
                    .param("id", media.id())
                    .update();
            publisher.fail(postId, rejected.reason.message);
        });
    }
}
