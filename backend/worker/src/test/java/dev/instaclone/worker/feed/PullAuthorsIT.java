package dev.instaclone.worker.feed;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.feed.AuthorPostsStore;
import dev.instaclone.common.feed.FeedJobs;
import dev.instaclone.common.feed.TimelineStore;
import dev.instaclone.common.id.IdGenerator;
import dev.instaclone.common.media.MediaJobs;
import dev.instaclone.worker.jobs.JobsIntegrationTest;
import dev.instaclone.worker.media.PostPublishedHandler;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Pull authors: classification with hysteresis, no fan-out for them, and demotion backfill. */
class PullAuthorsIT extends JobsIntegrationTest {

    static final Duration WAIT = Duration.ofSeconds(30);

    @Autowired
    IdGenerator ids;

    @Autowired
    TimelineStore timelines;

    @Autowired
    AuthorPostsStore authorPosts;

    @Autowired
    PullAuthorClassifier classifier;

    @Autowired
    PostPublishedHandler publishedHandler;

    @Autowired
    AuthorBackfillHandler authorBackfillHandler;

    @Autowired
    InMemorySpanExporter spans;

    @Autowired
    SdkTracerProvider tracerProvider;

    @BeforeEach
    void noPullAuthors() {
        // Classification runs over the whole shared users table.
        jdbc.update("UPDATE users SET pull_author = false");
    }

    @Test
    void promotesAtTheThresholdAndDemotesOnlyBelowNinetyPercentWithABackfill() {
        long atThreshold = insertUser(100);
        long below = insertUser(99);
        double reclassifications = timerCount("feed.reclassify");
        resetSpans();

        PullAuthorClassifier.Result promoted = classifier.reclassify(100);
        assertThat(promoted.promoted()).contains(atThreshold).doesNotContain(below);

        setFollowerCount(atThreshold, 90);
        assertThat(classifier.reclassify(100).demoted()).doesNotContain(atThreshold);
        assertThat(pullAuthor(atThreshold)).isTrue();

        setFollowerCount(atThreshold, 89);
        assertThat(classifier.reclassify(100).demoted()).containsExactly(atThreshold);
        assertThat(pullAuthor(atThreshold)).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM jobs WHERE type = ? AND (payload->>'authorId')::bigint = ?",
                Integer.class, FeedJobs.BACKFILL_AUTHOR, atThreshold)).isEqualTo(1);
        assertThat(timerCount("feed.reclassify") - reclassifications).isEqualTo(3);
        tracerProvider.forceFlush().join(5, TimeUnit.SECONDS);
        assertThat(spans.getFinishedSpanItems()).filteredOn(span -> span.getName().equals("feed.reclassify")).hasSize(3);
    }

    @Test
    void anAuthorOscillatingAroundTheDefaultThresholdChangesModeAtMostOnce() {
        long author = insertUser(9_950);
        List<Boolean> modes = new ArrayList<>();
        for (int count : new int[] {9_950, 10_050, 9_950, 10_050, 9_950, 10_050, 9_950}) {
            setFollowerCount(author, count);
            classifier.reclassify(10_000);
            modes.add(pullAuthor(author));
        }

        int changes = 0;
        for (int i = 1; i < modes.size(); i++) {
            changes += modes.get(i).equals(modes.get(i - 1)) ? 0 : 1;
        }
        assertThat(changes).isEqualTo(1);
    }

    @Test
    void aPullAuthorsPostReachesNoFollowerTimelineButTheirOwnAndTheirRecentPosts() {
        long author = insertUser(0);
        List<Long> followers = new ArrayList<>();
        for (int i = 0; i < 150; i++) {
            followers.add(insertUser(0));
        }
        followAll(followers, author);
        assertThat(classifier.reclassify(100).promoted()).contains(author);
        List<Long> active = followers.subList(0, 3);
        active.forEach(timelines::createSentinel);
        timelines.createSentinel(author);
        authorPosts.rebuild(author, List.of());
        long post = insertPost(author);
        double skipped = meters.counter("feed.fanout.skipped", "reason", "pull_author").count();
        double entries = meters.counter("feed.fanout.entries").count();
        startRunner("pull-fanout", publishedHandler);

        long job = enqueue(MediaJobs.POST_PUBLISHED, new MediaJobs.PostPublished(post));
        awaitState(job, "SUCCEEDED", WAIT);

        for (long follower : active) {
            assertThat(timeline(follower)).isEmpty();
        }
        assertThat(timeline(author)).containsExactly(post);
        assertThat(authorPosts.slice(author, null, 10)).extracting(TimelineStore.Entry::postId).containsExactly(post);
        assertThat(meters.counter("feed.fanout.skipped", "reason", "pull_author").count() - skipped).isEqualTo(1);
        assertThat(meters.counter("feed.fanout.entries").count() - entries).isZero();
    }

    @Test
    void aDemotionPushesTheNewestTwentyPostsOnceAndLaterPostsArePushed() {
        long author = insertUser(0);
        List<Long> followers = List.of(insertUser(0), insertUser(0));
        followAll(followers, author);
        jdbc.update("UPDATE users SET pull_author = true WHERE id = ?", author);
        List<Long> newestFirst = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            newestFirst.addFirst(insertPost(author));
        }
        authorPosts.rebuild(author, newestFirst);
        followers.forEach(timelines::createSentinel);
        double backfills = timerCount("feed.backfill_author");
        resetSpans();
        startRunner("demotion", authorBackfillHandler, publishedHandler);

        assertThat(classifier.reclassify(100).demoted()).containsExactly(author);
        awaitJobs(FeedJobs.BACKFILL_AUTHOR, 1);
        // A repeated backfill (a retry) adds nothing.
        awaitState(enqueue(FeedJobs.BACKFILL_AUTHOR, new FeedJobs.BackfillAuthor(author)), "SUCCEEDED", WAIT);

        for (long follower : followers) {
            assertThat(timeline(follower)).containsExactlyElementsOf(newestFirst.subList(0, FeedJobs.BACKFILL_POSTS));
        }
        assertThat(authorPosts.exists(author)).isFalse();
        assertThat(timerCount("feed.backfill_author") - backfills).isEqualTo(2);
        tracerProvider.forceFlush().join(5, TimeUnit.SECONDS);
        List<SpanData> finished = spans.getFinishedSpanItems();
        SpanData backfill = finished.stream().filter(span -> span.getName().equals("feed.backfill_author")).findFirst()
                .orElseThrow();
        assertThat(finished).filteredOn(span -> span.getSpanId().equals(backfill.getParentSpanId()))
                .extracting(SpanData::getName).containsExactly("job " + FeedJobs.BACKFILL_AUTHOR);

        long later = insertPost(author);
        awaitState(enqueue(MediaJobs.POST_PUBLISHED, new MediaJobs.PostPublished(later)), "SUCCEEDED", WAIT);
        for (long follower : followers) {
            assertThat(timeline(follower).getFirst()).isEqualTo(later);
        }
    }

    /** Exports what earlier tests still have in the batch processor first, so it is not counted here. */
    private void resetSpans() {
        tracerProvider.forceFlush().join(5, TimeUnit.SECONDS);
        spans.reset();
    }

    private void awaitJobs(String type, int succeeded) {
        await(WAIT, () -> jdbc.queryForObject("SELECT count(*) FROM jobs WHERE type = ? AND state = 'SUCCEEDED'",
                Integer.class, type) == succeeded);
    }

    private List<Long> timeline(long userId) {
        return timelines.slice(userId, null, TimelineStore.CAP).stream().map(TimelineStore.Entry::postId).toList();
    }

    private boolean pullAuthor(long userId) {
        return jdbc.queryForObject("SELECT pull_author FROM users WHERE id = ?", Boolean.class, userId);
    }

    private double timerCount(String name) {
        var timer = meters.find(name).timer();
        return timer == null ? 0 : timer.count();
    }

    private long insertUser(int followerCount) {
        long id = ids.next();
        jdbc.update("INSERT INTO users (id, username, email, password_hash, created_at, updated_at, follower_count) "
                + "VALUES (?, ?, ?, 'x', now(), now(), ?)", id, "p" + id, "p" + id + "@example.com", followerCount);
        return id;
    }

    private void setFollowerCount(long userId, int count) {
        jdbc.update("UPDATE users SET follower_count = ? WHERE id = ?", count, userId);
    }

    /** Real follow rows with the counters a follow keeps. */
    private void followAll(List<Long> followers, long followee) {
        jdbc.batchUpdate("INSERT INTO follows (follower_id, followee_id) VALUES (?, ?)",
                followers.stream().map(f -> new Object[] {f, followee}).toList());
        jdbc.batchUpdate("UPDATE users SET following_count = following_count + 1 WHERE id = ?",
                followers.stream().map(f -> new Object[] {f}).toList());
        jdbc.update("UPDATE users SET follower_count = follower_count + ? WHERE id = ?", followers.size(), followee);
    }

    private long insertPost(long author) {
        long id = ids.next();
        jdbc.update("INSERT INTO posts (id, author_id, caption, created_at, status, published_at) "
                + "VALUES (?, ?, '', now(), 'PUBLISHED', now())", id, author);
        jdbc.update("UPDATE users SET post_count = post_count + 1 WHERE id = ?", author);
        return id;
    }
}
