package dev.instaclone.worker.jobs;

/**
 * Executes jobs of one type. Delivery is at least once, so {@code handle} MUST be idempotent:
 * running it twice for the same job leaves the same result as once (use {@link JobContext#jobId()}
 * to deduplicate). Throw {@link PermanentJobFailure} for errors a retry cannot fix; any other
 * exception is retried with backoff.
 *
 * <p>By default the handler's database writes and the job's completion commit in one
 * transaction. Handlers doing slow work outside Postgres (image processing) return false from
 * {@link #transactional()} and keep their own transactions short.
 */
public interface JobHandler<P> {

    String type();

    Class<P> payloadType();

    void handle(JobContext context, P payload) throws Exception;

    default boolean transactional() {
        return true;
    }
}
