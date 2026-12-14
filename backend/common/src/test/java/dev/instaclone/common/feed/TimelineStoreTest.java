package dev.instaclone.common.feed;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.f4b6a3.tsid.TsidFactory;
import dev.instaclone.common.page.KeysetCursor;
import dev.instaclone.common.test.SharedValkey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

class TimelineStoreTest {

    private static final long EPOCH_MS = 1_700_000_000_000L;

    private static StringRedisTemplate redis;
    private static TimelineStore store;
    private static final AtomicLong USERS = new AtomicLong(1);

    private final List<Long> users = new ArrayList<>();

    @BeforeAll
    static void connect() {
        LettuceConnectionFactory factory = new LettuceConnectionFactory(
                SharedValkey.VALKEY.getHost(), SharedValkey.VALKEY.getMappedPort(6379));
        factory.afterPropertiesSet();
        redis = new StringRedisTemplate(factory);
        redis.afterPropertiesSet();
        store = new TimelineStore(redis);
    }

    @AfterEach
    void deleteTimelines() {
        for (long userId : users) {
            redis.delete(TimelineStore.key(userId));
        }
    }

    @Test
    void capsAt300AndASecondInsertDoesNotDuplicate() {
        long userId = user();
        store.createSentinel(userId);
        List<Long> posts = posts(305);
        for (long postId : posts) {
            assertThat(store.insertIfExists(userId, postId)).isTrue();
        }
        assertThat(store.insertIfExists(userId, posts.getLast())).isTrue();

        List<TimelineStore.Entry> timeline = store.slice(userId, null, TimelineStore.CAP);
        assertThat(timeline).hasSize(TimelineStore.CAP);
        assertThat(timeline).extracting(TimelineStore.Entry::postId)
                .doesNotContain(posts.getFirst(), posts.get(4))
                .contains(posts.getLast())
                .doesNotHaveDuplicates();
        assertThat(redis.opsForZSet().score(TimelineStore.key(userId), TimelineStore.SENTINEL)).isNull();
    }

    @Test
    void insertDoesNothingWhenTheTimelineIsMissingAndDoesNotResetTtl() {
        long missing = user();
        long postId = posts(1).getFirst();

        assertThat(store.insertIfExists(missing, postId)).isFalse();
        assertThat(redis.hasKey(TimelineStore.key(missing))).isFalse();

        long userId = user();
        store.createSentinel(userId);
        redis.expire(TimelineStore.key(userId), Duration.ofSeconds(40));
        assertThat(store.insertIfExists(userId, postId)).isTrue();

        Long ttl = redis.getExpire(TimelineStore.key(userId));
        assertThat(ttl).isNotNull().isBetween(1L, 40L);
    }

    @Test
    void sliceSkipsTheSentinelAndContinuesFromTheCursor() {
        long userId = user();
        store.createSentinel(userId);
        List<Long> posts = posts(5);
        store.bulkAdd(userId, posts);

        List<TimelineStore.Entry> first = store.slice(userId, null, 2);
        assertThat(first).extracting(TimelineStore.Entry::postId).containsExactly(posts.get(4), posts.get(3));

        KeysetCursor cursor = new KeysetCursor(first.getLast().score(), first.getLast().postId());
        List<TimelineStore.Entry> rest = store.slice(userId, cursor, 10);
        assertThat(rest).extracting(TimelineStore.Entry::postId)
                .containsExactly(posts.get(2), posts.get(1), posts.get(0));

        Long ttl = redis.getExpire(TimelineStore.key(userId));
        assertThat(ttl).isNotNull().isGreaterThan(TimelineStore.TTL.minusDays(1).toSeconds());
    }

    @Test
    void sameMillisecondOrdersByIdDescending() {
        long userId = user();
        store.createSentinel(userId);
        TsidFactory factory = TsidFactory.builder()
                .withClock(Clock.fixed(Instant.ofEpochMilli(EPOCH_MS), ZoneOffset.UTC))
                .build();
        long first = factory.create().toLong();
        long second = factory.create().toLong();
        store.bulkAdd(userId, List.of(first, second));

        assertThat(store.slice(userId, null, 10)).extracting(TimelineStore.Entry::postId)
                .containsExactly(Math.max(first, second), Math.min(first, second));
    }

    @Test
    void removeDropsOnlyTheNamedPosts() {
        long userId = user();
        store.createSentinel(userId);
        List<Long> posts = posts(3);
        store.bulkAdd(userId, posts);

        store.remove(userId, List.of(posts.get(1)));

        assertThat(store.slice(userId, null, 10)).extracting(TimelineStore.Entry::postId)
                .containsExactly(posts.get(2), posts.get(0));
    }

    private long user() {
        long userId = USERS.incrementAndGet();
        users.add(userId);
        return userId;
    }

    /** Ids whose creation times increase by one millisecond, oldest first. */
    private static List<Long> posts(int count) {
        AtomicLong millis = new AtomicLong(EPOCH_MS);
        TsidFactory factory = TsidFactory.builder().withTimeFunction(millis::incrementAndGet).build();
        List<Long> ids = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ids.add(factory.create().toLong());
        }
        return ids;
    }
}
