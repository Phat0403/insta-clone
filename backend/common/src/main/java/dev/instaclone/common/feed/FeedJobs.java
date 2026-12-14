package dev.instaclone.common.feed;

/** Timeline job types and payloads, shared by the api (which enqueues) and the worker. */
public final class FeedJobs {

    /** After a follow: the followee's newest published posts into the follower's timeline. */
    public static final String BACKFILL = "feed.backfill";

    /** How many of the followee's posts a follow backfills. */
    public static final int BACKFILL_POSTS = 20;

    private FeedJobs() {
    }

    public record Backfill(long followerId, long followeeId) {
    }
}
