package dev.instaclone.worker.media;

import dev.instaclone.common.media.MediaJobs;
import dev.instaclone.worker.feed.TimelineFanout;
import dev.instaclone.worker.jobs.JobContext;
import dev.instaclone.worker.jobs.JobHandler;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * {@code post.published}: runs once per post after it became visible (the publish transaction
 * enqueues it). Delivers the post to its followers' timelines first, then records the timers, so a
 * failed delivery records nothing and the retry that succeeds records each timer once:
 * {@code posts.upload_to_visible} (create to published) and {@code feed.publish_to_timeline}
 * (published to delivered). A post deleted or not published by now is skipped. Whether the author
 * is a pull author is read here, at delivery time, so a reclassification applies to the next post.
 */
@Component
public class PostPublishedHandler implements JobHandler<MediaJobs.PostPublished> {

    private static final Logger log = LoggerFactory.getLogger(PostPublishedHandler.class);

    private final JdbcClient jdbc;
    private final TimelineFanout fanout;
    private final Clock clock;
    private final Timer uploadToVisible;
    private final Timer publishToTimeline;

    public PostPublishedHandler(JdbcClient jdbc, TimelineFanout fanout, Clock clock, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.fanout = fanout;
        this.clock = clock;
        this.uploadToVisible = Timer.builder("posts.upload_to_visible")
                .description("Time from creating a post to it being visible to others")
                .publishPercentileHistogram()
                .register(meters);
        this.publishToTimeline = Timer.builder("feed.publish_to_timeline")
                .description("Time from a post being published to its delivery into followers' timelines")
                .publishPercentileHistogram()
                .register(meters);
    }

    @Override
    public String type() {
        return MediaJobs.POST_PUBLISHED;
    }

    @Override
    public Class<MediaJobs.PostPublished> payloadType() {
        return MediaJobs.PostPublished.class;
    }

    @Override
    public void handle(JobContext context, MediaJobs.PostPublished payload) {
        jdbc.sql("""
                SELECT p.author_id, p.created_at, p.published_at, u.pull_author
                FROM posts p JOIN users u ON u.id = p.author_id
                WHERE p.id = :id AND p.status = 'PUBLISHED'""")
                .param("id", payload.postId())
                .query((rs, i) -> new Published(rs.getLong("author_id"), rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("published_at").toInstant(), rs.getBoolean("pull_author")))
                .optional()
                .ifPresent(post -> {
                    int delivered = fanout.deliver(payload.postId(), post.authorId(), post.pullAuthor());
                    Duration visible = Duration.between(post.createdAt(), post.publishedAt());
                    uploadToVisible.record(visible);
                    publishToTimeline.record(Duration.between(post.publishedAt(), clock.instant()));
                    log.info("post {} visible {} ms after creation, delivered to {} timelines", payload.postId(),
                            visible.toMillis(), delivered);
                });
    }

    private record Published(long authorId, Instant createdAt, Instant publishedAt, boolean pullAuthor) {
    }
}
