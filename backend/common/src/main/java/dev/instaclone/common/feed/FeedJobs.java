package dev.instaclone.common.feed;

/** Timeline job types and payloads, shared by the api (which enqueues) and the worker. */
public final class FeedJobs {

    /** After a follow: the followee's newest published posts into the follower's timeline. */
    public static final String BACKFILL = "feed.backfill";

    /**
     * After a pull author was demoted to regular delivery: their newest published posts into
     * their followers' timelines, then their recent-posts set is dropped.
     */
    public static final String BACKFILL_AUTHOR = "feed.backfill_author";

    /** How many of the followee's posts a follow (or a demotion) backfills. */
    public static final int BACKFILL_POSTS = 20;

    private FeedJobs() {
    }

    public record Backfill(long followerId, long followeeId) {
    }

    public record BackfillAuthor(long authorId) {
    }
}
