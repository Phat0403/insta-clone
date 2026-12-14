package dev.instaclone.common.media;

import dev.instaclone.common.jobs.JobQueue;
import java.time.Duration;
import java.util.List;

/**
 * The media pipeline's job types and payloads, shared by the api (which enqueues) and the worker
 * (which handles). Payloads carry ids and keys only.
 */
public final class MediaJobs {

    /** Process every image of a post, then publish it (or fail it). */
    public static final String PROCESS_POST_MEDIA = "post.process-media";
    /** Runs once per post after it became PUBLISHED: the hook for downstream work. */
    public static final String POST_PUBLISHED = "post.published";
    /** Deletes originals and outputs nothing references any more. */
    public static final String CLEANUP = "media.cleanup";

    /** One job processes a whole post, one image after the other; an image takes seconds at most. */
    public static final JobQueue.Options PROCESS_OPTIONS = JobQueue.Options.DEFAULT
            .withMaxAttempts(8)
            .withLease(Duration.ofMinutes(2));

    private MediaJobs() {
    }

    public record ProcessPostMedia(long postId) {
    }

    public record PostPublished(long postId) {
    }

    /**
     * {@code originals}: objects to delete (unless still referenced by an unprocessed media row);
     * {@code contentHashes}: hex SHA-256 values whose outputs go unless a media row still uses them.
     */
    public record Cleanup(List<StoredObject> originals, List<String> contentHashes) {
    }

    /** {@code location}: a {@code media.original_bucket} value. */
    public record StoredObject(String location, String key) {
    }
}
