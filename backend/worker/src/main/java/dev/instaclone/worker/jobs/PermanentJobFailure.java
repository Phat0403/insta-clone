package dev.instaclone.worker.jobs;

/** A failure no retry can fix (e.g. the referenced row is gone or the input is invalid): the job goes dead at once. */
public class PermanentJobFailure extends RuntimeException {

    public PermanentJobFailure(String message) {
        super(message);
    }

    public PermanentJobFailure(String message, Throwable cause) {
        super(message, cause);
    }
}
