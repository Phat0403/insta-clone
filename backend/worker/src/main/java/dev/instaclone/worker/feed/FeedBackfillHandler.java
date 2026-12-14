package dev.instaclone.worker.feed;

import dev.instaclone.common.feed.FeedJobs;
import dev.instaclone.common.feed.TimelineStore;
import dev.instaclone.worker.jobs.JobContext;
import dev.instaclone.worker.jobs.JobHandler;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * {@code feed.backfill}: after a follow, the followee's newest published posts go into the
 * follower's timeline if the follower has one (without one, their next read rebuilds it from
 * Postgres, followee included). Skipped when the follow is gone by the time the job runs.
 * Re-running inserts the same members again, which changes nothing.
 */
@Component
public class FeedBackfillHandler implements JobHandler<FeedJobs.Backfill> {

    private final JdbcClient jdbc;
    private final TimelineStore timelines;
    private final ObservationRegistry observations;

    public FeedBackfillHandler(JdbcClient jdbc, TimelineStore timelines, ObservationRegistry observations) {
        this.jdbc = jdbc;
        this.timelines = timelines;
        this.observations = observations;
    }

    @Override
    public String type() {
        return FeedJobs.BACKFILL;
    }

    @Override
    public Class<FeedJobs.Backfill> payloadType() {
        return FeedJobs.Backfill.class;
    }

    @Override
    public void handle(JobContext context, FeedJobs.Backfill payload) {
        Observation.createNotStarted("feed.backfill", observations).observe(() -> {
            boolean following = jdbc.sql(
                            "SELECT EXISTS (SELECT 1 FROM follows WHERE follower_id = :follower AND followee_id = :followee)")
                    .param("follower", payload.followerId())
                    .param("followee", payload.followeeId())
                    .query(Boolean.class)
                    .single();
            if (!following) {
                return;
            }
            List<Long> posts = jdbc.sql("""
                    SELECT id FROM posts WHERE author_id = :followee AND status = 'PUBLISHED'
                    ORDER BY id DESC LIMIT :count""")
                    .param("followee", payload.followeeId())
                    .param("count", FeedJobs.BACKFILL_POSTS)
                    .query(Long.class)
                    .list();
            if (!posts.isEmpty()) {
                timelines.insertIfExists(payload.followerId(), posts);
            }
        });
    }
}
