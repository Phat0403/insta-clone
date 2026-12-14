package dev.instaclone.worker.feed;

import dev.instaclone.common.feed.FeedJobs;
import dev.instaclone.common.jobs.JobQueue;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Periodically sets {@code users.pull_author} from {@code follower_count}: promoted at the
 * threshold, demoted only below 90% of it, so an author hovering around the threshold changes
 * mode at most once. A demotion enqueues {@code feed.backfill_author} in the same transaction.
 * The follow transaction never does this work. Safe to run on several workers at once: both
 * updates are conditional.
 */
@Component
public class PullAuthorClassifier {

    private static final Logger log = LoggerFactory.getLogger(PullAuthorClassifier.class);

    private final JdbcClient jdbc;
    private final JobQueue jobs;
    private final TransactionTemplate transactions;
    private final FeedWorkerProperties properties;
    private final ObservationRegistry observations;
    private final Counter promotions;
    private final Counter demotions;
    private final AtomicLong pullAuthors = new AtomicLong();

    public PullAuthorClassifier(JdbcClient jdbc, JobQueue jobs, TransactionTemplate transactions,
            FeedWorkerProperties properties, ObservationRegistry observations, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.transactions = transactions;
        this.properties = properties;
        this.observations = observations;
        this.promotions = Counter.builder("feed.reclassify.changes").tag("change", "promoted")
                .description("Authors switched between push and pull delivery").register(meters);
        this.demotions = Counter.builder("feed.reclassify.changes").tag("change", "demoted")
                .description("Authors switched between push and pull delivery").register(meters);
        Gauge.builder("feed.pull_authors", pullAuthors, AtomicLong::get)
                .description("Authors whose posts are merged at read time").register(meters);
    }

    @Scheduled(fixedDelayString = "${app.feed.reclassify-interval:5m}",
            initialDelayString = "${app.feed.reclassify-interval:5m}")
    public void run() {
        reclassify(properties.celebrityThreshold());
    }

    public Result reclassify(int threshold) {
        return Observation.createNotStarted("feed.reclassify", observations).observe(() -> {
            Result result = transactions.execute(status -> {
                List<Long> promoted = jdbc.sql("""
                        UPDATE users SET pull_author = true
                        WHERE NOT pull_author AND follower_count >= :threshold
                        RETURNING id""")
                        .param("threshold", threshold)
                        .query(Long.class)
                        .list();
                // Below 90% of the threshold; integer arithmetic keeps it exact.
                List<Long> demoted = jdbc.sql("""
                        UPDATE users SET pull_author = false
                        WHERE pull_author AND follower_count * 10 < :threshold * 9
                        RETURNING id""")
                        .param("threshold", threshold)
                        .query(Long.class)
                        .list();
                demoted.forEach(id -> jobs.enqueue(FeedJobs.BACKFILL_AUTHOR, new FeedJobs.BackfillAuthor(id)));
                return new Result(promoted, demoted);
            });
            promotions.increment(result.promoted().size());
            demotions.increment(result.demoted().size());
            pullAuthors.set(jdbc.sql("SELECT count(*) FROM users WHERE pull_author").query(Long.class).single());
            if (!result.promoted().isEmpty() || !result.demoted().isEmpty()) {
                log.info("pull authors: promoted {}, demoted {}", result.promoted(), result.demoted());
            }
            return result;
        });
    }

    public record Result(List<Long> promoted, List<Long> demoted) {
    }
}
