package dev.instaclone.worker.feed;

import dev.instaclone.common.feed.AuthorPostsStore;
import dev.instaclone.common.feed.FeedJobs;
import dev.instaclone.worker.jobs.JobContext;
import dev.instaclone.worker.jobs.JobHandler;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * {@code feed.backfill_author}: a pull author was demoted, so readers stop merging their recent
 * posts; this pushes the newest published ones into followers' timelines and drops the
 * recent-posts set. Skipped when the author was promoted again meanwhile. Older posts stay
 * reachable through the feed's Postgres fallback past the cached window.
 */
@Component
public class AuthorBackfillHandler implements JobHandler<FeedJobs.BackfillAuthor> {

    private final JdbcClient jdbc;
    private final TimelineFanout fanout;
    private final AuthorPostsStore authorPosts;
    private final ObservationRegistry observations;

    public AuthorBackfillHandler(JdbcClient jdbc, TimelineFanout fanout, AuthorPostsStore authorPosts,
            ObservationRegistry observations) {
        this.jdbc = jdbc;
        this.fanout = fanout;
        this.authorPosts = authorPosts;
        this.observations = observations;
    }

    @Override
    public String type() {
        return FeedJobs.BACKFILL_AUTHOR;
    }

    @Override
    public Class<FeedJobs.BackfillAuthor> payloadType() {
        return FeedJobs.BackfillAuthor.class;
    }

    @Override
    public void handle(JobContext context, FeedJobs.BackfillAuthor payload) {
        Observation observation = Observation.createNotStarted("feed.backfill_author", observations)
                .highCardinalityKeyValue("author.id", Long.toString(payload.authorId()));
        observation.observe(() -> {
            boolean stillPull = jdbc.sql("SELECT pull_author FROM users WHERE id = :id")
                    .param("id", payload.authorId())
                    .query(Boolean.class)
                    .optional()
                    .orElse(true);
            if (stillPull) {
                return;
            }
            List<Long> posts = jdbc.sql("""
                    SELECT id FROM posts WHERE author_id = :author AND status = 'PUBLISHED'
                    ORDER BY id DESC LIMIT :count""")
                    .param("author", payload.authorId())
                    .param("count", FeedJobs.BACKFILL_POSTS)
                    .query(Long.class)
                    .list();
            observation.highCardinalityKeyValue("backfill.written",
                    Integer.toString(fanout.pushRecent(payload.authorId(), posts)));
            authorPosts.delete(payload.authorId());
        });
    }
}
