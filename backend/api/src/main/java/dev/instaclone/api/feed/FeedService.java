package dev.instaclone.api.feed;

import dev.instaclone.api.post.PostHydrator;
import dev.instaclone.api.post.PostView;
import dev.instaclone.common.page.KeysetCursor;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Tier 1 home feed: fan-out on read, one query over the people you follow plus yourself,
 * newest first. Deliberately untuned beyond indexes: it is the baseline the load tests measure
 * and the Tier 2 timelines are compared against (docs/architecture/feed.md).
 */
@Service
public class FeedService {

    /**
     * Feed query: the newest posts of each followee and of the reader (at most a page each, via
     * the (author_id, id desc) index), merged newest first. Cost grows with the number of follows,
     * which is the point of the baseline. The obvious {@code author_id IN (followees)} form gets a
     * nested-loop plan that compares every recent post with every followee (seconds at 2,000
     * follows); see docs/architecture/feed.md. Posts not yet published only appear in their
     * author's own feed.
     */
    private static final String FEED_SQL = """
            SELECT p.*
            FROM (SELECT f.followee_id AS id FROM follows f WHERE f.follower_id = :viewer
                  UNION ALL SELECT :viewer) a
            CROSS JOIN LATERAL (
                SELECT %s FROM posts
                WHERE author_id = a.id AND %s%s
                ORDER BY id DESC
                LIMIT :fetch) p
            ORDER BY p.id DESC
            LIMIT :fetch""";

    private final JdbcClient jdbc;
    private final PostHydrator hydrator;
    private final ObservationRegistry observations;

    public FeedService(JdbcClient jdbc, PostHydrator hydrator, ObservationRegistry observations) {
        this.jdbc = jdbc;
        this.hydrator = hydrator;
        this.observations = observations;
    }

    /**
     * One page: 1 feed query + 3 hydration queries, whatever the page size. Timed as
     * {@code feed.read} (tag {@code strategy=naive}; the timelines add {@code strategy=timeline}).
     */
    @Transactional(readOnly = true)
    public FeedPage read(long readerId, KeysetCursor cursor, int limit) {
        Observation observation = Observation.createNotStarted("feed.read", observations)
                .lowCardinalityKeyValue("strategy", "naive");
        return observation.observe(() -> {
            JdbcClient.StatementSpec statement = jdbc.sql(FEED_SQL.formatted(PostHydrator.COLUMNS,
                            PostHydrator.VISIBLE_TO_VIEWER, cursor == null ? "" : "\n  AND id < :after"))
                    .param("viewer", readerId)
                    .param("fetch", limit + 1);
            if (cursor != null) {
                statement = statement.param("after", cursor.id());
            }
            List<PostHydrator.PostRow> rows = statement.query((rs, i) -> PostHydrator.row(rs)).list();
            boolean hasMore = rows.size() > limit;
            List<PostHydrator.PostRow> page = hasMore ? rows.subList(0, limit) : rows;
            observation.highCardinalityKeyValue("feed.items", Integer.toString(page.size()));
            String next = hasMore ? KeysetCursor.ofTsid(page.getLast().id()).encode() : null;
            return new FeedPage(hydrator.hydrate(page, readerId), next);
        });
    }

    public record FeedPage(List<PostView> items, String nextCursor) {
    }
}
