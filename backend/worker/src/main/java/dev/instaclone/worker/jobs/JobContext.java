package dev.instaclone.worker.jobs;

/**
 * What a handler knows about the execution: the job's stable id (the deduplication key), its
 * type, and which attempt this is (attempts count from 1 and include crashed executions).
 */
public record JobContext(long jobId, String type, int attempt, int maxAttempts) {

    /** True when a failure now makes the job dead: the moment to record a final domain failure. */
    public boolean isLastAttempt() {
        return attempt >= maxAttempts;
    }
}
