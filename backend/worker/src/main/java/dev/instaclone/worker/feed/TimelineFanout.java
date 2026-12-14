package dev.instaclone.worker.feed;

import dev.instaclone.common.feed.TimelineStore;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Fan-out on write: one published post into the timelines of its author and every follower who
 * has a timeline (an active reader). Followers are paged by the existing
 * {@code (followee_id, created_at, follower_id)} index; each page is one Valkey round trip.
 *
 * <p>No checkpoint: a retry starts again from the first page and re-inserting a member is a
 * no-op, so a retried delivery never duplicates. A follow made while the fan-out runs may be
 * missed here; its own {@code feed.backfill} job covers it.
 */
@Component
public class TimelineFanout {

    private final JdbcClient jdbc;
    private final TimelineStore timelines;
    private final ObservationRegistry observations;
    private final Counter entries;
    private final int batchSize;

    public TimelineFanout(JdbcClient jdbc, TimelineStore timelines, ObservationRegistry observations,
            MeterRegistry meters, @Value("${app.feed.fanout-batch-size:1000}") int batchSize) {
        this.jdbc = jdbc;
        this.timelines = timelines;
        this.observations = observations;
        this.entries = Counter.builder("feed.fanout.entries")
                .description("Timeline entries written by fan-out")
                .register(meters);
        this.batchSize = batchSize;
    }

    /** Returns how many timelines received the post. */
    public int deliver(long postId, long authorId) {
        Observation fanout = Observation.createNotStarted("feed.fanout", observations)
                .highCardinalityKeyValue("post.id", Long.toString(postId));
        return fanout.observe(() -> {
            int written = timelines.insertIntoExisting(List.of(authorId), postId);
            int followers = 0;
            int batches = 0;
            Page page = null;
            do {
                page = followers(authorId, page);
                if (page.ids().isEmpty()) {
                    break;
                }
                List<Long> ids = page.ids();
                written += Observation.createNotStarted("feed.fanout.batch", observations)
                        .highCardinalityKeyValue("batch.size", Integer.toString(ids.size()))
                        .observe(() -> timelines.insertIntoExisting(ids, postId));
                followers += ids.size();
                batches++;
            } while (page.ids().size() == batchSize);
            fanout.highCardinalityKeyValue("fanout.followers", Integer.toString(followers))
                    .highCardinalityKeyValue("fanout.batches", Integer.toString(batches))
                    .highCardinalityKeyValue("fanout.written", Integer.toString(written));
            entries.increment(written);
            return written;
        });
    }

    /** The next page of followers after {@code previous} (null: the first page). */
    private Page followers(long authorId, Page previous) {
        String after = previous == null ? "" : " AND (created_at, follower_id) < (:at, :id)";
        JdbcClient.StatementSpec statement = jdbc.sql("""
                SELECT follower_id, created_at FROM follows
                WHERE followee_id = :author%s
                ORDER BY created_at DESC, follower_id DESC
                LIMIT :batch""".formatted(after))
                .param("author", authorId)
                .param("batch", batchSize);
        if (previous != null) {
            statement = statement.param("at", Timestamp.from(previous.lastAt())).param("id", previous.lastId());
        }
        List<Follower> rows = statement
                .query((rs, i) -> new Follower(rs.getLong("follower_id"), rs.getTimestamp("created_at").toInstant()))
                .list();
        return rows.isEmpty()
                ? new Page(List.of(), null, 0)
                : new Page(rows.stream().map(Follower::id).toList(), rows.getLast().at(), rows.getLast().id());
    }

    private record Follower(long id, Instant at) {
    }

    private record Page(List<Long> ids, Instant lastAt, long lastId) {
    }
}
