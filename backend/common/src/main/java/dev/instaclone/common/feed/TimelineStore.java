package dev.instaclone.common.feed;

import dev.instaclone.common.id.PostIds;
import dev.instaclone.common.page.KeysetCursor;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * One Valkey sorted set per user ({@code tl:<userId>}), member = post id, score = the post's
 * creation time in epoch milliseconds. The key is a cache: missing means "rebuild me", and an
 * insert does nothing unless the key already exists, so inactive users cost no memory.
 *
 * <p>Equal scores are ordered by the member. Valkey compares members as strings, so the id is
 * stored zero-padded: lexicographic order is then numeric order, and
 * {@code (score desc, id desc)} matches {@code ORDER BY id DESC}.
 *
 * <p>A sentinel member {@code ~} at score {@code -inf} marks a set that is being rebuilt. Inserts
 * then see the key; the sentinel itself is never returned and is the first member trimmed once
 * the set is full, so a sentinel still present means nothing was ever trimmed since the rebuild.
 *
 * <p>The same sorted-set operations serve the high-follower authors' recent-post sets
 * ({@link AuthorPostsStore}), which have no TTL; they take a key here.
 */
@Component
public class TimelineStore {

    public static final int CAP = 300;
    public static final Duration TTL = Duration.ofDays(30);
    /** Lowest-sorted member. Not a post id, so readers skip it. */
    public static final String SENTINEL = "~";

    /**
     * Insert only when the set exists. Trim to {@link #CAP} highest scores. Does not touch the
     * TTL: a delivery must not keep an inactive user's timeline alive.
     */
    private static final RedisScript<Long> INSERT_IF_EXISTS = RedisScript.of("""
            if redis.call('EXISTS', KEYS[1]) == 0 then
              return 0
            end
            redis.call('ZADD', KEYS[1], ARGV[1], ARGV[2])
            redis.call('ZREMRANGEBYRANK', KEYS[1], '0', ARGV[3])
            return 1
            """, Long.class);

    /**
     * One post into many timelines in one round trip (fan-out): each key that exists gets it,
     * trimmed; missing keys are skipped. Returns how many timelines were written.
     */
    private static final RedisScript<Long> INSERT_INTO_MANY = RedisScript.of("""
            local written = 0
            for i = 1, #KEYS do
              if redis.call('EXISTS', KEYS[i]) == 1 then
                redis.call('ZADD', KEYS[i], ARGV[1], ARGV[2])
                redis.call('ZREMRANGEBYRANK', KEYS[i], '0', ARGV[3])
                written = written + 1
              end
            end
            return written
            """, Long.class);

    /** Many posts into one existing set (follow backfill); nothing when the key is missing. */
    private static final RedisScript<Long> INSERT_MANY_IF_EXISTS = RedisScript.of("""
            if redis.call('EXISTS', KEYS[1]) == 0 then
              return 0
            end
            local zargs = {}
            for i = 2, #ARGV do
              zargs[#zargs + 1] = ARGV[i]
            end
            if #zargs > 0 then
              redis.call('ZADD', KEYS[1], unpack(zargs))
            end
            redis.call('ZREMRANGEBYRANK', KEYS[1], '0', ARGV[1])
            return 1
            """, Long.class);

    /**
     * One window of the set at or below a score, highest first, from an offset; refreshes the TTL
     * when {@code ARGV[4]} is positive. The (score, id) tie-break against the cursor is applied
     * in Java: a post id does not fit in a Lua number.
     */
    private static final RedisScript<List> SLICE = RedisScript.of("""
            local rows = redis.call('ZREVRANGEBYSCORE', KEYS[1], ARGV[1], '-inf', 'WITHSCORES', 'LIMIT', ARGV[2], ARGV[3])
            if tonumber(ARGV[4]) > 0 and redis.call('EXISTS', KEYS[1]) == 1 then
              redis.call('EXPIRE', KEYS[1], ARGV[4])
            end
            return rows
            """, List.class);

    /**
     * {@code ARGV}: ttl seconds (0 = none), trim stop rank, then score/member pairs. Creates the
     * key if needed (a rebuild writes into the sentinel key).
     */
    private static final RedisScript<Long> BULK_ADD = RedisScript.of("""
            if #ARGV > 2 then
              local zargs = {}
              for i = 3, #ARGV do
                zargs[#zargs + 1] = ARGV[i]
              end
              redis.call('ZADD', KEYS[1], unpack(zargs))
            end
            redis.call('ZREMRANGEBYRANK', KEYS[1], '0', ARGV[2])
            if tonumber(ARGV[1]) > 0 then
              redis.call('EXPIRE', KEYS[1], ARGV[1])
            end
            return redis.call('ZCARD', KEYS[1])
            """, Long.class);

    private final StringRedisTemplate redis;

    public TimelineStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public static String key(long userId) {
        return "tl:" + userId;
    }

    /**
     * Adds {@code postId} when {@code tl:<userId>} already exists. Returns false when the key is
     * absent (the insert is skipped and the key is not created).
     */
    public boolean insertIfExists(long userId, long postId) {
        return insertIfExistsAt(key(userId), postId);
    }

    /** Fan-out: {@code postId} into every existing timeline among {@code userIds}; returns how many. */
    public int insertIntoExisting(List<Long> userIds, long postId) {
        if (userIds.isEmpty()) {
            return 0;
        }
        Long written = redis.execute(INSERT_INTO_MANY, userIds.stream().map(TimelineStore::key).toList(),
                Long.toString(PostIds.epochMillis(postId)), member(postId), trimStop());
        return written == null ? 0 : written.intValue();
    }

    /** Backfill: {@code postIds} into {@code tl:<userId>} if it exists; false when it does not. */
    public boolean insertIfExists(long userId, List<Long> postIds) {
        List<String> args = new ArrayList<>(1 + postIds.size() * 2);
        args.add(trimStop());
        for (long postId : postIds) {
            args.add(Long.toString(PostIds.epochMillis(postId)));
            args.add(member(postId));
        }
        Long wrote = redis.execute(INSERT_MANY_IF_EXISTS, List.of(key(userId)), args.toArray());
        return wrote != null && wrote == 1L;
    }

    public boolean exists(long userId) {
        return existsAt(key(userId));
    }

    public void delete(long userId) {
        redis.delete(key(userId));
    }

    /** Creates the key with the sentinel so later inserts are no longer skipped. */
    public void createSentinel(long userId) {
        createSentinelAt(key(userId));
    }

    /** Adds posts (set semantics), trims to {@link #CAP} and sets the activity TTL. */
    public void bulkAdd(long userId, List<Long> postIds) {
        bulkAddAt(key(userId), postIds, TTL);
    }

    public void remove(long userId, Collection<Long> postIds) {
        removeAt(key(userId), postIds);
    }

    /**
     * Up to {@code limit} entries strictly older than {@code cursor} (null = the newest),
     * highest score then highest id first. Refreshes the TTL. The sentinel is never included.
     */
    public List<Entry> slice(long userId, KeysetCursor cursor, int limit) {
        return sliceAt(key(userId), cursor, limit, TTL);
    }

    public record Entry(long postId, long score) {
    }

    boolean insertIfExistsAt(String key, long postId) {
        Long wrote = redis.execute(INSERT_IF_EXISTS, List.of(key),
                Long.toString(PostIds.epochMillis(postId)), member(postId), trimStop());
        return wrote != null && wrote == 1L;
    }

    void deleteAt(String key) {
        redis.delete(key);
    }

    boolean existsAt(String key) {
        return Boolean.TRUE.equals(redis.hasKey(key));
    }

    boolean hasSentinelAt(String key) {
        return redis.opsForZSet().score(key, SENTINEL) != null;
    }

    void createSentinelAt(String key) {
        redis.opsForZSet().add(key, SENTINEL, Double.NEGATIVE_INFINITY);
    }

    /** {@code ttl} null: no expiry. */
    void bulkAddAt(String key, List<Long> postIds, Duration ttl) {
        List<String> args = new ArrayList<>(2 + postIds.size() * 2);
        args.add(ttl == null ? "0" : Long.toString(ttl.toSeconds()));
        args.add(trimStop());
        for (long postId : postIds) {
            args.add(Long.toString(PostIds.epochMillis(postId)));
            args.add(member(postId));
        }
        redis.execute(BULK_ADD, List.of(key), args.toArray());
    }

    void removeAt(String key, Collection<Long> postIds) {
        if (postIds.isEmpty()) {
            return;
        }
        String[] members = postIds.stream().map(TimelineStore::member).toArray(String[]::new);
        redis.opsForZSet().remove(key, (Object[]) members);
    }

    /**
     * Windows start at the cursor's score (inclusive) and move down by offset, so rows that share
     * the cursor's millisecond are never skipped: those at or above the cursor id are dropped in
     * Java, the rest are kept. {@code ttl} null: no refresh.
     */
    List<Entry> sliceAt(String key, KeysetCursor cursor, int limit, Duration ttl) {
        List<Entry> out = new ArrayList<>(limit);
        String max = cursor == null ? "+inf" : Long.toString(cursor.sortKey());
        String ttlArg = ttl == null ? "0" : Long.toString(ttl.toSeconds());
        int fetch = Math.max(limit * 2, 16);
        int offset = 0;
        while (out.size() < limit) {
            List<String> flat = flat(redis.execute(SLICE, List.of(key), max, Integer.toString(offset),
                    Integer.toString(fetch), ttlArg));
            for (int i = 0; i < flat.size() && out.size() < limit; i += 2) {
                String member = flat.get(i);
                if (SENTINEL.equals(member)) {
                    continue;
                }
                long id = Long.parseLong(member);
                long score = (long) Double.parseDouble(flat.get(i + 1));
                if (cursor != null && score == cursor.sortKey() && id >= cursor.id()) {
                    continue;
                }
                out.add(new Entry(id, score));
            }
            if (flat.size() / 2 < fetch) {
                break;
            }
            offset += fetch;
        }
        return out;
    }

    /** 20 digits, so equal scores sort numerically rather than as raw decimal strings. */
    static String member(long postId) {
        return "%020d".formatted(postId);
    }

    /** Rank stop that keeps the {@link #CAP} highest-scored members. */
    private static String trimStop() {
        return Integer.toString(-(CAP + 1));
    }

    private static List<String> flat(List<?> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<String> flat = new ArrayList<>(rows.size());
        for (Object row : rows) {
            flat.add(String.valueOf(row));
        }
        return flat;
    }
}
