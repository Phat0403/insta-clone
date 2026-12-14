package dev.instaclone.api.feed;

/** Valkey could not serve the timeline. The feed falls back to Postgres. */
class TimelineUnavailable extends RuntimeException {

    TimelineUnavailable(RuntimeException cause) {
        super(cause);
    }
}
