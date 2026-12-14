package dev.instaclone.api.feed;

import dev.instaclone.api.post.PostHydrator;
import dev.instaclone.common.page.KeysetCursor;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Fan-out on read: one query over the people you follow plus yourself, newest first. Cost grows
 * with the number of follows, which is the baseline the timeline cache is compared against.
 * The {@code author_id IN (followees)} form gets a nested-loop plan that compares every recent
 * post with every followee; the per-author {@code LATERAL} does not (docs/architecture/feed.md).
 */
@Component
class NaiveFeed {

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

    NaiveFeed(JdbcClient jdbc, PostHydrator hydrator) {
        this.jdbc = jdbc;
        this.hydrator = hydrator;
    }

    /** One page, including the author's not-yet-published posts. One extra row tells us there is a next page. */
    FeedService.FeedPage page(long readerId, KeysetCursor cursor, int limit) {
        List<PostHydrator.PostRow> rows = rows(readerId, cursor, limit + 1, false);
        boolean hasMore = rows.size() > limit;
        List<PostHydrator.PostRow> page = hasMore ? rows.subList(0, limit) : rows;
        String next = hasMore ? KeysetCursor.ofTsid(page.getLast().id()).encode() : null;
        return new FeedService.FeedPage(hydrator.hydrate(page, readerId), next);
    }

    /**
     * Newest {@code limit} rows. {@code publishedOnly} is the rebuild: the cache stores published
     * posts, while a normal read also keeps the author's PROCESSING and FAILED posts.
     */
    List<PostHydrator.PostRow> rows(long readerId, KeysetCursor cursor, int limit, boolean publishedOnly) {
        String visible = publishedOnly ? "status = 'PUBLISHED'" : PostHydrator.VISIBLE_TO_VIEWER;
        JdbcClient.StatementSpec statement = jdbc.sql(FEED_SQL.formatted(PostHydrator.COLUMNS, visible,
                        cursor == null ? "" : "\n  AND id < :after"))
                .param("viewer", readerId)
                .param("fetch", limit);
        if (cursor != null) {
            statement = statement.param("after", cursor.id());
        }
        return statement.query((rs, i) -> PostHydrator.row(rs)).list();
    }
}
