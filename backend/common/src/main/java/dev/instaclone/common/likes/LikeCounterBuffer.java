package dev.instaclone.common.likes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Like-count changes waiting to be applied to {@code posts.like_count}: a hash of post id to delta
 * ({@code likes:pending}) and, per post, the last time it changed ({@code likes:touched}). The api
 * records a delta after a like row was really inserted or deleted; the worker swaps the hash to
 * {@code likes:flushing} in one step, applies it, and deletes it. All of it is safe to lose: the
 * worker repairs counts from {@code post_likes} ({@code likes:epoch} tells it that data was lost).
 */
@Component
public class LikeCounterBuffer {

    public static final String PENDING = "likes:pending";
    public static final String FLUSHING = "likes:flushing";
    public static final String TOUCHED = "likes:touched";
    public static final String EPOCH = "likes:epoch";

    private static final RedisScript<Long> RECORD = RedisScript.of("""
            redis.call('HINCRBY', KEYS[1], ARGV[1], ARGV[2])
            redis.call('ZADD', KEYS[2], ARGV[3], ARGV[1])
            return 1
            """, Long.class);

    /**
     * A leftover {@code likes:flushing} (a run that stopped half way) is returned again; otherwise
     * the pending hash becomes the flushing one, and new deltas start a fresh pending hash.
     */
    private static final RedisScript<List> TAKE = RedisScript.of("""
            if redis.call('EXISTS', KEYS[2]) == 0 and redis.call('EXISTS', KEYS[1]) == 1 then
              redis.call('RENAME', KEYS[1], KEYS[2])
            end
            return redis.call('HGETALL', KEYS[2])
            """, List.class);

    private final StringRedisTemplate redis;

    public LikeCounterBuffer(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public void record(long postId, int delta, long nowMillis) {
        redis.execute(RECORD, List.of(PENDING, TOUCHED), Long.toString(postId), Integer.toString(delta),
                Long.toString(nowMillis));
    }

    /** The delta not yet applied for {@code postId} (0 when none). */
    public long pending(long postId) {
        Object value = redis.opsForHash().get(PENDING, Long.toString(postId));
        return value == null ? 0 : Long.parseLong(value.toString());
    }

    /** Posts among {@code postIds} with a delta waiting. */
    public List<Long> pendingAmong(List<Long> postIds) {
        if (postIds.isEmpty()) {
            return List.of();
        }
        List<Object> values = redis.opsForHash().multiGet(PENDING, postIds.stream().map(id -> (Object) id.toString())
                .toList());
        List<Long> pending = new ArrayList<>();
        for (int i = 0; i < postIds.size(); i++) {
            if (values.get(i) != null) {
                pending.add(postIds.get(i));
            }
        }
        return pending;
    }

    /** The deltas to apply now, keyed by post id; see {@link #TAKE}. */
    public Map<Long, Long> takeForFlush() {
        List<?> flat = redis.execute(TAKE, List.of(PENDING, FLUSHING));
        Map<Long, Long> deltas = new HashMap<>();
        if (flat != null) {
            for (int i = 0; i + 1 < flat.size(); i += 2) {
                deltas.put(Long.valueOf(flat.get(i).toString()), Long.valueOf(flat.get(i + 1).toString()));
            }
        }
        return deltas;
    }

    public void dropFlushing() {
        redis.delete(FLUSHING);
    }

    /** After detected data loss: whatever is left is incomplete, the repair recounts everything. */
    public void dropPendingAndFlushing() {
        redis.delete(List.of(PENDING, FLUSHING));
    }

    public long pendingPosts() {
        Long size = redis.opsForHash().size(PENDING);
        return size == null ? 0 : size;
    }

    /** Posts last changed in {@code [fromMillis, toMillis]}. */
    public List<Long> touchedBetween(long fromMillis, long toMillis) {
        var ids = redis.opsForZSet().rangeByScore(TOUCHED, fromMillis, toMillis);
        return ids == null ? List.of() : ids.stream().map(Long::valueOf).toList();
    }

    public void forgetTouchedBefore(long millis) {
        redis.opsForZSet().removeRangeByScore(TOUCHED, Double.NEGATIVE_INFINITY, millis - 1);
    }

    /**
     * Writes a fresh epoch if there is none; true when it was missing, meaning Valkey lost its data
     * (or this is the first run ever): buffered deltas may be gone.
     */
    public boolean renewEpochIfMissing() {
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(EPOCH, UUID.randomUUID().toString()));
    }
}
