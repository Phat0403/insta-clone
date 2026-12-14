package dev.instaclone.worker.feed;

import dev.instaclone.common.feed.AuthorPostsStore;
import dev.instaclone.common.feed.TimelineStore;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.function.ToIntFunction;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Fan-out on write: one published post into the timelines of its author and every follower who
 * has a timeline (an active reader). Followers are paged by the existing
 * {@code (followee_id, created_at, follower_id)} index; each page is one Valkey round trip.
 *
 * <p>Pull authors (high-follower accounts) are not fanned out: their post goes into their own
 * timeline and their recent-posts set, and readers merge that set in. Fan-out cost per post is
 * therefore bounded by the celebrity threshold.
 *
 * <p>No checkpoint: a retry starts again from the first page and re-inserting a member is a
 * no-op, so a retried delivery never duplicates. A follow made while the fan-out runs may be
 * missed here; its own {@code feed.backfill} job covers it.
 */
@Component
public class TimelineFanout {

    private final JdbcClient jdbc;
    private final TimelineStore timelines;
    private final AuthorPostsStore authorPosts;
    private final ObservationRegistry observations;
    private final Counter entries;
    private final Counter skipped;
    private final int batchSize;

    public TimelineFanout(JdbcClient jdbc, TimelineStore timelines, AuthorPostsStore authorPosts,
            ObservationRegistry observations, MeterRegistry meters, FeedWorkerProperties properties) {
        this.jdbc = jdbc;
        this.timelines = timelines;
        this.authorPosts = authorPosts;
        this.observations = observations;
        this.entries = Counter.builder("feed.fanout.entries")
                .description("Follower timeline entries written by fan-out")
                .register(meters);
        this.skipped = Counter.builder("feed.fanout.skipped")
                .description("Published posts not fanned out to followers")
                .tag("reason", "pull_author")
                .register(meters);
        this.batchSize = properties.fanoutBatchSize();
    }

    /** Returns how many follower timelines received the post (0 for a pull author). */
    public int deliver(long postId, long authorId, boolean pullAuthor) {
        Observation fanout = Observation.createNotStarted("feed.fanout", observations)
                .highCardinalityKeyValue("post.id", Long.toString(postId))
                .lowCardinalityKeyValue("fanout.mode", pullAuthor ? "pull" : "push");
        return fanout.observe(() -> {
            timelines.insertIntoExisting(List.of(authorId), postId);
            if (pullAuthor) {
                authorPosts.insertIfExists(authorId, postId);
                skipped.increment();
                fanout.highCardinalityKeyValue("fanout.written", "0");
                return 0;
            }
            Delivery delivery = toFollowers(authorId, batch -> timelines.insertIntoExisting(batch, postId));
            fanout.highCardinalityKeyValue("fanout.followers", Integer.toString(delivery.followers()))
                    .highCardinalityKeyValue("fanout.batches", Integer.toString(delivery.batches()))
                    .highCardinalityKeyValue("fanout.written", Integer.toString(delivery.written()));
            entries.increment(delivery.written());
            return delivery.written();
        });
    }

    /**
     * After a demotion: each of {@code postIds} into every follower timeline that exists, one
     * round trip per post and follower page. Returns how many entries were written.
     */
    public int pushRecent(long authorId, List<Long> postIds) {
        Delivery delivery = toFollowers(authorId, batch -> {
            int written = 0;
            for (long postId : postIds) {
                written += timelines.insertIntoExisting(batch, postId);
            }
            return written;
        });
        entries.increment(delivery.written());
        return delivery.written();
    }

    private Delivery toFollowers(long authorId, ToIntFunction<List<Long>> write) {
        int written = 0;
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
                    .observe(() -> write.applyAsInt(ids));
            followers += ids.size();
            batches++;
        } while (page.ids().size() == batchSize);
        return new Delivery(followers, batches, written);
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

    private record Delivery(int followers, int batches, int written) {
    }

    private record Follower(long id, Instant at) {
    }

    private record Page(List<Long> ids, Instant lastAt, long lastId) {
    }
}
