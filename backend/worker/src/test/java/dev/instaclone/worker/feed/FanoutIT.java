package dev.instaclone.worker.feed;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.feed.AuthorPostsStore;
import dev.instaclone.common.feed.FeedJobs;
import dev.instaclone.common.feed.TimelineStore;
import dev.instaclone.common.id.IdGenerator;
import dev.instaclone.common.media.MediaJobs;
import dev.instaclone.common.media.PostPublisher;
import dev.instaclone.worker.jobs.JobsIntegrationTest;
import dev.instaclone.worker.media.PostPublishedHandler;
import io.micrometer.observation.ObservationRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Delivery into timelines: fan-out on publish, the author's own post, follow backfill. */
class FanoutIT extends JobsIntegrationTest {

    static final Duration WAIT = Duration.ofSeconds(30);

    @Autowired
    IdGenerator ids;

    @Autowired
    JdbcClient jdbcClient;

    @Autowired
    TimelineStore timelines;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    PostPublishedHandler publishedHandler;

    @Autowired
    FeedBackfillHandler backfillHandler;

    @Autowired
    PostPublisher publisher;

    @Autowired
    ObservationRegistry observations;

    @Autowired
    Clock clock;

    @Test
    void activeFollowersReceiveThePostAndFollowersWithoutATimelineGetNone() {
        long author = insertUser();
        long active = insertUser();
        long inactive = insertUser();
        follow(active, author);
        follow(inactive, author);
        timelines.createSentinel(active);
        long post = insertPost(author, "PUBLISHED");
        double visibleBefore = timerCount("posts.upload_to_visible");
        double deliveredBefore = timerCount("feed.publish_to_timeline");
        startRunner("fanout", publishedHandler);

        long job = enqueue(MediaJobs.POST_PUBLISHED, new MediaJobs.PostPublished(post));
        awaitState(job, "SUCCEEDED", WAIT);

        assertThat(timeline(active)).containsExactly(post);
        assertThat(timelines.exists(inactive)).isFalse();
        assertThat(timelines.exists(author)).isFalse();
        assertThat(timerCount("posts.upload_to_visible") - visibleBefore).isEqualTo(1);
        assertThat(timerCount("feed.publish_to_timeline") - deliveredBefore).isEqualTo(1);
    }

    @Test
    void aPostThatIsNotPublishedIsNotDelivered() {
        long author = insertUser();
        long follower = insertUser();
        follow(follower, author);
        timelines.createSentinel(follower);
        long failed = insertPost(author, "FAILED");
        startRunner("fanout-failed", publishedHandler);

        long job = enqueue(MediaJobs.POST_PUBLISHED, new MediaJobs.PostPublished(failed));
        awaitState(job, "SUCCEEDED", WAIT);

        assertThat(timeline(follower)).isEmpty();
    }

    @Test
    void aRetryAfterAPartialDeliveryLeavesOneEntryPerFollowerAndOneTimerSample() {
        long author = insertUser();
        List<Long> followers = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            long follower = insertUser();
            follow(follower, author);
            timelines.createSentinel(follower);
            followers.add(follower);
        }
        long post = insertPost(author, "PUBLISHED");
        // Calls: the author, the first batch of two followers, then the second batch, which fails once.
        AtomicInteger calls = new AtomicInteger();
        TimelineStore flaky = new TimelineStore(redis) {
            @Override
            public int insertIntoExisting(List<Long> userIds, long postId) {
                if (calls.incrementAndGet() == 3) {
                    throw new RedisConnectionFailureException("injected after the first batch");
                }
                return super.insertIntoExisting(userIds, postId);
            }
        };
        PostPublishedHandler handler = new PostPublishedHandler(jdbcClient, new TimelineFanout(jdbcClient, flaky,
                new AuthorPostsStore(flaky), observations, meters, new FeedWorkerProperties(2, null, null)), clock, meters);
        double deliveredBefore = timerCount("feed.publish_to_timeline");
        startRunner("fanout-retry", handler);

        long job = enqueue(MediaJobs.POST_PUBLISHED, new MediaJobs.PostPublished(post));
        awaitState(job, "SUCCEEDED", WAIT);

        assertThat(attempts(job)).isEqualTo(2);
        for (long follower : followers) {
            assertThat(timeline(follower)).containsExactly(post);
        }
        assertThat(timerCount("feed.publish_to_timeline") - deliveredBefore).isEqualTo(1);
    }

    @Test
    void theAuthorHasTheirPostAsSoonAsThePublishCommits() {
        long author = insertUser();
        timelines.createSentinel(author);
        long post = insertPost(author, "PROCESSING");

        // No runner: post.published stays pending, so only the after-commit insert can deliver it.
        transactions.executeWithoutResult(status -> assertThat(publisher.publish(post)).isTrue());

        assertThat(timeline(author)).containsExactly(post);
        assertThat(jdbc.queryForObject("SELECT state FROM jobs WHERE type = ?", String.class,
                MediaJobs.POST_PUBLISHED)).isEqualTo("PENDING");
    }

    @Test
    void anActiveFollowerHasAPublishedPostWithinTheFreshnessBound() {
        long author = insertUser();
        long follower = insertUser();
        follow(follower, author);
        timelines.createSentinel(follower);
        long post = insertPost(author, "PROCESSING");
        double deliveredBefore = timerCount("feed.publish_to_timeline");
        startRunner("fresh", publishedHandler);

        transactions.executeWithoutResult(status -> publisher.publish(post));

        await(WAIT, () -> timeline(follower).contains(post));
        await(WAIT, () -> timerCount("feed.publish_to_timeline") - deliveredBefore == 1);
    }

    @Test
    void aFollowBackfillsTheNewestTwentyPublishedPostsOnceEvenWhenRepeated() {
        long followee = insertUser();
        long follower = insertUser();
        List<Long> published = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            published.addFirst(insertPost(followee, "PUBLISHED"));
        }
        insertPost(followee, "PROCESSING");
        follow(follower, followee);
        timelines.createSentinel(follower);
        startRunner("backfill", backfillHandler);

        // Unfollow and follow again enqueue a second backfill for the same pair.
        for (int i = 0; i < 2; i++) {
            long job = enqueue(FeedJobs.BACKFILL, new FeedJobs.Backfill(follower, followee));
            awaitState(job, "SUCCEEDED", WAIT);
        }

        assertThat(timeline(follower)).containsExactlyElementsOf(published.subList(0, FeedJobs.BACKFILL_POSTS));
    }

    @Test
    void aBackfillAfterTheFollowIsGoneWritesNothing() {
        long followee = insertUser();
        long follower = insertUser();
        insertPost(followee, "PUBLISHED");
        timelines.createSentinel(follower);
        startRunner("backfill-gone", backfillHandler);

        long job = enqueue(FeedJobs.BACKFILL, new FeedJobs.Backfill(follower, followee));
        awaitState(job, "SUCCEEDED", WAIT);

        assertThat(timeline(follower)).isEmpty();
    }

    private List<Long> timeline(long userId) {
        return timelines.slice(userId, null, TimelineStore.CAP).stream().map(TimelineStore.Entry::postId).toList();
    }

    private double timerCount(String name) {
        var timer = meters.find(name).timer();
        return timer == null ? 0 : timer.count();
    }

    private long insertUser() {
        long id = ids.next();
        jdbc.update("INSERT INTO users (id, username, email, password_hash, created_at, updated_at) "
                + "VALUES (?, ?, ?, 'x', now(), now())", id, "f" + id, "f" + id + "@example.com");
        return id;
    }

    /** Keeps the counters a real follow would change. */
    private void follow(long follower, long followee) {
        jdbc.update("INSERT INTO follows (follower_id, followee_id) VALUES (?, ?)", follower, followee);
        jdbc.update("UPDATE users SET following_count = following_count + 1 WHERE id = ?", follower);
        jdbc.update("UPDATE users SET follower_count = follower_count + 1 WHERE id = ?", followee);
    }

    /**
     * A post without media; a PUBLISHED one is counted in post_count like the publisher does.
     * Times come from the application clock, as the publisher writes them: the database
     * container's clock can run ahead of it, which would make delivery timers negative.
     */
    private long insertPost(long author, String status) {
        long id = ids.next();
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.update("INSERT INTO posts (id, author_id, caption, created_at, status, published_at) "
                        + "VALUES (?, ?, '', ?, ?, CASE WHEN ? = 'PUBLISHED' THEN ?::timestamptz END)",
                id, author, now, status, status, now);
        if ("PUBLISHED".equals(status)) {
            jdbc.update("UPDATE users SET post_count = post_count + 1 WHERE id = ?", author);
        }
        return id;
    }
}
