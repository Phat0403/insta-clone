package dev.instaclone.worker.media;

import dev.instaclone.common.media.MediaJobs;
import dev.instaclone.worker.jobs.JobContext;
import dev.instaclone.worker.jobs.JobHandler;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * {@code post.published}: runs once per post after it became visible (the publish transaction
 * enqueues it). Records {@code posts.upload_to_visible}, the time from create-post to published;
 * the home timelines add fan-out here.
 */
@Component
public class PostPublishedHandler implements JobHandler<MediaJobs.PostPublished> {

    private static final Logger log = LoggerFactory.getLogger(PostPublishedHandler.class);

    private final JdbcClient jdbc;
    private final Timer uploadToVisible;

    public PostPublishedHandler(JdbcClient jdbc, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.uploadToVisible = Timer.builder("posts.upload_to_visible")
                .description("Time from creating a post to it being visible to others")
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
        jdbc.sql("SELECT created_at, published_at FROM posts WHERE id = :id AND status = 'PUBLISHED'")
                .param("id", payload.postId())
                .query((rs, i) -> Duration.between(rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("published_at").toInstant()))
                .optional()
                .ifPresent(elapsed -> {
                    uploadToVisible.record(elapsed);
                    log.info("post {} visible {} ms after creation", payload.postId(), elapsed.toMillis());
                });
    }
}
