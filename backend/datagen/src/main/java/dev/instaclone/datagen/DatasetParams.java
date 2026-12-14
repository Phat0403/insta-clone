package dev.instaclone.datagen;

import java.time.Duration;
import java.time.Instant;

/**
 * What to generate. Same values (and schema version) give the same dataset, byte for byte.
 *
 * @param seed root of every random stream
 * @param users exact number of users
 * @param posts target number of posts (the result is within about 1%)
 * @param avgFollows target mean of follows per user
 * @param celebrities accounts with 15% to 45% of all users as followers (15k-45k at the default size)
 * @param windowDays posts, likes and comments fall in the last {@code windowDays} before {@code anchor}
 * @param anchor latest possible timestamp; fixed by default so runs do not depend on the clock
 * @param password the one password every synthetic user logs in with
 */
public record DatasetParams(long seed, int users, int posts, int avgFollows, int celebrities, int windowDays,
        Instant anchor, String password) {

    public static final int DEFAULT_USERS = 100_000;
    public static final int DEFAULT_POSTS = 1_000_000;
    public static final int DEFAULT_AVG_FOLLOWS = 200;
    public static final int DEFAULT_CELEBRITIES = 5;
    public static final int DEFAULT_WINDOW_DAYS = 90;
    public static final Instant DEFAULT_ANCHOR = Instant.parse("2026-12-01T00:00:00Z");

    public DatasetParams {
        require(users >= 10, "--users must be at least 10");
        require(posts >= 0, "--posts must not be negative");
        require(avgFollows >= 0 && avgFollows < users, "--avg-follows must be between 0 and users - 1");
        require(celebrities >= 0 && celebrities <= users / 10, "--celebrities must be between 0 and users / 10");
        require(windowDays >= 1 && windowDays <= 365, "--window-days must be between 1 and 365");
        require(anchor != null, "--anchor is required");
        require(password != null && password.length() >= 8, "--password must have at least 8 characters");
    }

    public static DatasetParams defaults(long seed, String password) {
        return new DatasetParams(seed, DEFAULT_USERS, DEFAULT_POSTS, DEFAULT_AVG_FOLLOWS, DEFAULT_CELEBRITIES,
                DEFAULT_WINDOW_DAYS, DEFAULT_ANCHOR, password);
    }

    public long anchorMs() {
        return anchor.toEpochMilli();
    }

    public long windowStartMs() {
        return anchor.minus(Duration.ofDays(windowDays)).toEpochMilli();
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
