package dev.instaclone.api.feed;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Which of a reader's followees are pull authors, cached in {@code pf:<readerId>} for 60 s. The
 * follow service forgets the entry after that reader's follow or unfollow commits, so a new
 * follow of a pull author shows on the very next read; a reclassification shows within 60 s.
 */
@Component
public class PullAuthors {

    static final Duration CACHE_TTL = Duration.ofSeconds(60);

    private final JdbcClient jdbc;
    private final StringRedisTemplate redis;

    public PullAuthors(JdbcClient jdbc, StringRedisTemplate redis) {
        this.jdbc = jdbc;
        this.redis = redis;
    }

    static String key(long readerId) {
        return "pf:" + readerId;
    }

    List<Long> of(long readerId) {
        String cached = redis.opsForValue().get(key(readerId));
        if (cached != null) {
            return cached.isEmpty() ? List.of() : Arrays.stream(cached.split(",")).map(Long::valueOf).toList();
        }
        List<Long> authors = jdbc.sql("""
                SELECT f.followee_id FROM follows f JOIN users u ON u.id = f.followee_id
                WHERE f.follower_id = :reader AND u.pull_author
                ORDER BY f.followee_id""")
                .param("reader", readerId)
                .query(Long.class)
                .list();
        redis.opsForValue().set(key(readerId), authors.stream().map(String::valueOf).collect(Collectors.joining(",")),
                CACHE_TTL);
        return authors;
    }

    /** Called after a follow or unfollow by {@code readerId} commits. */
    public void forget(long readerId) {
        redis.delete(key(readerId));
    }
}
