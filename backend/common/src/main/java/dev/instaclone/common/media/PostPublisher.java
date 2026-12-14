package dev.instaclone.common.media;

import dev.instaclone.common.feed.TimelineStore;
import dev.instaclone.common.jobs.JobQueue;
import java.sql.Timestamp;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The one way a post becomes visible: PROCESSING -> PUBLISHED, counted in the author's
 * {@code post_count} (which counts published posts only), with {@code post.published} enqueued in
 * the same transaction. The conditional update makes it happen at most once per post: a repeated
 * call, a deleted post or a FAILED post changes nothing and enqueues nothing.
 *
 * <p>Once the transaction commits, the post also goes into the author's own timeline (if they have
 * one), so the author sees it on their next read without waiting for {@code post.published}'s
 * fan-out. A Valkey failure there is only logged: the fan-out targets the author too.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class PostPublisher {

    private static final Logger log = LoggerFactory.getLogger(PostPublisher.class);

    private final JdbcClient jdbc;
    private final JobQueue jobs;
    private final Clock clock;
    private final TimelineStore timelines;

    public PostPublisher(JdbcClient jdbc, JobQueue jobs, Clock clock, TimelineStore timelines) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.clock = clock;
        this.timelines = timelines;
    }

    /** True only for the call that published the post. */
    public boolean publish(long postId) {
        Long authorId = jdbc.sql("""
                UPDATE posts SET status = 'PUBLISHED', published_at = :now
                WHERE id = :id AND status = 'PROCESSING'
                RETURNING author_id""")
                .param("now", Timestamp.from(clock.instant()))
                .param("id", postId)
                .query(Long.class)
                .optional()
                .orElse(null);
        if (authorId == null) {
            return false;
        }
        jdbc.sql("UPDATE users SET post_count = post_count + 1 WHERE id = :id").param("id", authorId).update();
        jobs.enqueue(MediaJobs.POST_PUBLISHED, new MediaJobs.PostPublished(postId));
        long author = authorId;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    timelines.insertIfExists(author, postId);
                } catch (RuntimeException e) {
                    log.warn("own-timeline insert for post {} failed, fan-out will deliver it: {}", postId, e.toString());
                }
            }
        });
        return true;
    }

    /** PROCESSING -> FAILED with a reason shown to the author; false when the post is not PROCESSING. */
    public boolean fail(long postId, String reason) {
        return jdbc.sql("UPDATE posts SET status = 'FAILED', failure_reason = :reason WHERE id = :id AND status = 'PROCESSING'")
                .param("reason", reason)
                .param("id", postId)
                .update() == 1;
    }
}
