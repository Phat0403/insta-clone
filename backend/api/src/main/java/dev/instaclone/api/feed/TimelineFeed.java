package dev.instaclone.api.feed;

import dev.instaclone.api.post.PostHydrator;
import dev.instaclone.common.feed.TimelineStore;
import dev.instaclone.common.page.KeysetCursor;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Home feed from the per-user timeline. A missing key is rebuilt from Postgres (published posts
 * only, newest {@link TimelineStore#CAP}) before the read. The author's PROCESSING and FAILED
 * posts are not cached; they are merged in on read, which is what the naive feed already shows
 * them and what a follower must not see.
 *
 * <p>Rows the viewer can no longer see (unfollowed, deleted) are dropped and removed from the
 * timeline. A short page after the timeline is exhausted continues with the naive query, so pages
 * past the cached window stay complete.
 */
@Component
class TimelineFeed {

    private static final String BY_IDS = """
            SELECT %s FROM posts
            WHERE id IN (:ids)
              AND (status = 'PUBLISHED' OR author_id = :viewer)
              AND (author_id = :viewer OR EXISTS (
                    SELECT 1 FROM follows f
                    WHERE f.follower_id = :viewer AND f.followee_id = posts.author_id))
            """;

    private static final String OWN_UNPUBLISHED = """
            SELECT %s FROM posts
            WHERE author_id = :viewer AND status <> 'PUBLISHED'%s
            ORDER BY id DESC
            LIMIT :fetch
            """;

    private final TimelineStore store;
    private final NaiveFeed naive;
    private final PostHydrator hydrator;
    private final JdbcClient jdbc;
    private final ObservationRegistry observations;
    private final MeterRegistry meters;

    TimelineFeed(TimelineStore store, NaiveFeed naive, PostHydrator hydrator, JdbcClient jdbc,
            ObservationRegistry observations, MeterRegistry meters) {
        this.store = store;
        this.naive = naive;
        this.hydrator = hydrator;
        this.jdbc = jdbc;
        this.observations = observations;
        this.meters = meters;
    }

    FeedService.FeedPage page(long readerId, KeysetCursor cursor, int limit) {
        return Observation.createNotStarted("feed.timeline.read", observations).observe(() -> {
            int want = limit + 1;
            boolean hit = redis(() -> store.exists(readerId));
            meters.counter("feed.timeline.reads", "result", hit ? "hit" : "miss").increment();
            if (!hit) {
                rebuild(readerId);
            }
            Cached cached = cachedRows(readerId, cursor, want);
            List<PostHydrator.PostRow> merged = merge(cached.rows(), ownUnpublished(readerId, cursor, want), want);
            if (merged.size() < want && cached.exhausted()) {
                KeysetCursor from = merged.isEmpty() ? cursor : KeysetCursor.ofTsid(merged.getLast().id());
                int missing = want - merged.size();
                List<PostHydrator.PostRow> tail = Observation.createNotStarted("feed.deep_page", observations)
                        .observe(() -> naive.rows(readerId, from, missing, false));
                merged = merge(merged, tail, want);
            }
            boolean hasMore = merged.size() > limit;
            List<PostHydrator.PostRow> page = hasMore ? merged.subList(0, limit) : merged;
            String next = hasMore ? KeysetCursor.ofTsid(page.getLast().id()).encode() : null;
            List<dev.instaclone.api.post.PostView> items = Observation.createNotStarted("feed.hydrate", observations)
                    .observe(() -> hydrator.hydrate(page, readerId));
            return new FeedService.FeedPage(items, next);
        });
    }

    private void rebuild(long readerId) {
        meters.counter("feed.timeline.rebuild").increment();
        Observation.createNotStarted("feed.timeline.rebuild", observations).observe(() -> {
            try {
                redis(() -> {
                    store.createSentinel(readerId);
                    return null;
                });
                List<Long> ids = naive.rows(readerId, null, TimelineStore.CAP, true).stream()
                        .map(PostHydrator.PostRow::id)
                        .toList();
                redis(() -> {
                    store.bulkAdd(readerId, ids);
                    return null;
                });
            } catch (RuntimeException failure) {
                // A sentinel without its posts would suppress the next rebuild.
                try {
                    store.delete(readerId);
                } catch (RuntimeException ignored) {
                    // The original failure is the one to surface.
                }
                throw failure;
            }
        });
    }

    /**
     * Up to {@code want} visible timeline rows, skipping at most two extra windows when unfollowed
     * and deleted ids underfill the page. Those ids are removed so the next read does not see them.
     */
    private Cached cachedRows(long readerId, KeysetCursor cursor, int want) {
        List<PostHydrator.PostRow> kept = new ArrayList<>(want);
        List<Long> dropped = new ArrayList<>();
        KeysetCursor position = cursor;
        boolean exhausted = false;
        for (int round = 0; kept.size() < want && round < 3; round++) {
            int fetch = Math.max((want - kept.size()) * 2, 1);
            KeysetCursor at = position;
            List<TimelineStore.Entry> window = redis(() -> store.slice(readerId, at, fetch));
            if (window.isEmpty()) {
                exhausted = true;
                break;
            }
            Map<Long, PostHydrator.PostRow> visible = load(readerId, window);
            for (TimelineStore.Entry entry : window) {
                PostHydrator.PostRow row = visible.get(entry.postId());
                if (row == null) {
                    dropped.add(entry.postId());
                } else {
                    kept.add(row);
                }
                position = KeysetCursor.ofTsid(entry.postId());
                if (kept.size() == want) {
                    break;
                }
            }
            if (window.size() < fetch) {
                exhausted = true;
                break;
            }
        }
        if (!dropped.isEmpty()) {
            meters.counter("feed.lazy.cleanup").increment(dropped.size());
            try {
                redis(() -> {
                    store.remove(readerId, dropped);
                    return null;
                });
            } catch (TimelineUnavailable ignored) {
                // The page is already filtered. A missed cleanup is retried on the next read.
            }
        }
        return new Cached(kept, exhausted);
    }

    private record Cached(List<PostHydrator.PostRow> rows, boolean exhausted) {
    }

    private Map<Long, PostHydrator.PostRow> load(long readerId, List<TimelineStore.Entry> window) {
        List<Long> ids = window.stream().map(TimelineStore.Entry::postId).toList();
        Map<Long, PostHydrator.PostRow> byId = new HashMap<>();
        jdbc.sql(BY_IDS.formatted(PostHydrator.COLUMNS))
                .param("ids", ids)
                .param("viewer", readerId)
                .query((rs, i) -> {
                    PostHydrator.PostRow row = PostHydrator.row(rs);
                    byId.put(row.id(), row);
                    return row;
                })
                .list();
        return byId;
    }

    private List<PostHydrator.PostRow> ownUnpublished(long readerId, KeysetCursor cursor, int limit) {
        JdbcClient.StatementSpec statement = jdbc.sql(OWN_UNPUBLISHED.formatted(PostHydrator.COLUMNS,
                        cursor == null ? "" : " AND id < :after"))
                .param("viewer", readerId)
                .param("fetch", limit);
        if (cursor != null) {
            statement = statement.param("after", cursor.id());
        }
        return statement.query((rs, i) -> PostHydrator.row(rs)).list();
    }

    /** Both inputs are newest-id first. Duplicate ids are kept once. */
    private static List<PostHydrator.PostRow> merge(List<PostHydrator.PostRow> first,
            List<PostHydrator.PostRow> second, int limit) {
        List<PostHydrator.PostRow> out = new ArrayList<>(Math.min(limit, first.size() + second.size()));
        int i = 0;
        int j = 0;
        while (out.size() < limit && (i < first.size() || j < second.size())) {
            boolean takeFirst = j >= second.size() || (i < first.size() && first.get(i).id() >= second.get(j).id());
            PostHydrator.PostRow next = takeFirst ? first.get(i++) : second.get(j++);
            if (out.isEmpty() || out.getLast().id() != next.id()) {
                out.add(next);
            }
        }
        return out;
    }

    /** Redis failures become {@link TimelineUnavailable} so the caller can serve the naive feed. */
    private <T> T redis(Supplier<T> call) {
        try {
            return call.call();
        } catch (RedisConnectionFailureException | RedisSystemException | QueryTimeoutException failure) {
            throw new TimelineUnavailable(failure);
        }
    }

    @FunctionalInterface
    private interface Supplier<T> {
        T call();
    }
}
