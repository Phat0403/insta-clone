package dev.instaclone.api.feed;

import dev.instaclone.api.post.PostHydrator;
import dev.instaclone.api.post.PostView;
import dev.instaclone.common.feed.AuthorPostsStore;
import dev.instaclone.common.feed.TimelineStore;
import dev.instaclone.common.id.PostIds;
import dev.instaclone.common.page.KeysetCursor;
import io.micrometer.core.instrument.DistributionSummary;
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
 * Home feed from the per-user timeline merged with the recent posts of followed pull authors
 * (high-follower accounts, not fanned out). Missing sets are rebuilt from Postgres before the
 * read: the timeline from the naive query (published only, newest {@link TimelineStore#CAP}), a
 * pull author's set from their own posts.
 *
 * <p>Candidates are hydrated with the reader's current follow set, so unfollowed authors and
 * deleted posts drop out (and are removed from the sets). The reader's own PROCESSING and FAILED
 * posts are never cached; they are merged in from Postgres for the range the caches covered.
 * Whatever the caches cannot cover (past the cached window, after too many dropped candidates)
 * comes from the naive query from the last covered position, so pages are always complete.
 */
@Component
class TimelineFeed {

    /** Above this many followed pull authors, their candidates come from one Postgres query. */
    static final int MAX_CACHED_PULL_AUTHORS = 100;
    private static final int MAX_ROUNDS = 3;

    private static final String BY_IDS = """
            SELECT %s FROM posts
            WHERE id IN (:ids)
              AND (status = 'PUBLISHED' OR author_id = :viewer)
              AND (author_id = :viewer OR EXISTS (
                    SELECT 1 FROM follows f
                    WHERE f.follower_id = :viewer AND f.followee_id = posts.author_id))
            """;

    private final TimelineStore store;
    private final AuthorPostsStore authorPosts;
    private final PullAuthors pullAuthors;
    private final NaiveFeed naive;
    private final PostHydrator hydrator;
    private final JdbcClient jdbc;
    private final ObservationRegistry observations;
    private final MeterRegistry meters;
    private final DistributionSummary pullAuthorsPerRead;

    TimelineFeed(TimelineStore store, AuthorPostsStore authorPosts, PullAuthors pullAuthors, NaiveFeed naive,
            PostHydrator hydrator, JdbcClient jdbc, ObservationRegistry observations, MeterRegistry meters) {
        this.store = store;
        this.authorPosts = authorPosts;
        this.pullAuthors = pullAuthors;
        this.naive = naive;
        this.hydrator = hydrator;
        this.jdbc = jdbc;
        this.observations = observations;
        this.meters = meters;
        this.pullAuthorsPerRead = DistributionSummary.builder("feed.pull_authors_per_read")
                .description("Followed pull authors merged into one feed read")
                .register(meters);
    }

    FeedService.FeedPage page(long readerId, KeysetCursor cursor, int limit) {
        return Observation.createNotStarted("feed.timeline.read", observations).observe(() -> {
            int want = limit + 1;
            boolean hit = redis(() -> store.exists(readerId));
            meters.counter("feed.timeline.reads", "result", hit ? "hit" : "miss").increment();
            if (!hit) {
                rebuild(readerId);
            }
            List<Long> pulled = redis(() -> pullAuthors.of(readerId));
            pullAuthorsPerRead.record(pulled.size());
            Merged cached = merged(readerId, cursor, want, pulled);
            List<PostHydrator.PostRow> rows = merge(cached.rows(), ownUnpublished(readerId, cursor, cached.coveredTo()),
                    want);
            if (rows.size() < want) {
                int missing = want - rows.size();
                List<PostHydrator.PostRow> tail = Observation.createNotStarted("feed.deep_page", observations)
                        .observe(() -> naive.rows(readerId, cached.coveredTo(), missing, false));
                rows = merge(rows, tail, want);
            }
            boolean hasMore = rows.size() > limit;
            List<PostHydrator.PostRow> page = hasMore ? rows.subList(0, limit) : rows;
            String next = hasMore ? KeysetCursor.ofTsid(page.getLast().id()).encode() : null;
            List<PostView> items = Observation.createNotStarted("feed.hydrate", observations)
                    .observe(() -> hydrator.hydrate(page, readerId));
            return new FeedService.FeedPage(items, next);
        });
    }

    /**
     * Visible rows from the merged caches after {@code cursor}, at most {@code want}, and the
     * position up to which the caches were consulted ({@code cursor} if not at all).
     */
    private Merged merged(long readerId, KeysetCursor cursor, int want, List<Long> pulled) {
        Observation observation = Observation.createNotStarted("feed.merge", observations)
                .highCardinalityKeyValue("pull.authors", Integer.toString(pulled.size()));
        return observation.observe(() -> {
            List<FeedMerge.Source> sources = sources(readerId, pulled);
            List<PostHydrator.PostRow> kept = new ArrayList<>(want);
            List<Long> dropped = new ArrayList<>();
            KeysetCursor position = cursor;
            int rounds = 0;
            int candidates = 0;
            while (kept.size() < want && rounds < MAX_ROUNDS) {
                rounds++;
                int fetch = Math.max((want - kept.size()) * 2, 2);
                FeedMerge.Window window = FeedMerge.next(sources, position, fetch);
                candidates += window.candidates();
                if (!window.entries().isEmpty()) {
                    Map<Long, PostHydrator.PostRow> visible = load(readerId, window.entries());
                    for (TimelineStore.Entry entry : window.entries()) {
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
                }
                if (window.next() != FeedMerge.Next.MORE) {
                    break;
                }
            }
            observation.highCardinalityKeyValue("pull.candidates", Integer.toString(candidates))
                    .highCardinalityKeyValue("merge.rounds", Integer.toString(rounds));
            cleanUp(readerId, pulled, dropped);
            return new Merged(kept, position);
        });
    }

    private List<FeedMerge.Source> sources(long readerId, List<Long> pulled) {
        List<FeedMerge.Source> sources = new ArrayList<>(1 + Math.min(pulled.size(), MAX_CACHED_PULL_AUTHORS));
        sources.add(new FeedMerge.Source() {
            @Override
            public List<TimelineStore.Entry> read(KeysetCursor after, int limit) {
                return redis(() -> store.slice(readerId, after, limit));
            }

            @Override
            public boolean completeWhenShort() {
                // Follow backfills add only the newest posts, so a timeline is never known complete.
                return false;
            }
        });
        if (pulled.size() > MAX_CACHED_PULL_AUTHORS) {
            sources.add(new FeedMerge.Source() {
                @Override
                public List<TimelineStore.Entry> read(KeysetCursor after, int limit) {
                    return recentPosts(pulled, after, limit);
                }

                @Override
                public boolean completeWhenShort() {
                    return true;
                }
            });
            return sources;
        }
        for (long author : pulled) {
            if (!redis(() -> authorPosts.exists(author))) {
                List<Long> newest = recentPosts(List.of(author), null, TimelineStore.CAP).stream()
                        .map(TimelineStore.Entry::postId).toList();
                redis(() -> {
                    authorPosts.rebuild(author, newest);
                    return null;
                });
            }
            sources.add(new FeedMerge.Source() {
                @Override
                public List<TimelineStore.Entry> read(KeysetCursor after, int limit) {
                    return redis(() -> authorPosts.slice(author, after, limit));
                }

                @Override
                public boolean completeWhenShort() {
                    return redis(() -> authorPosts.isComplete(author));
                }
            });
        }
        return sources;
    }

    /** Newest published posts of {@code authors} strictly after {@code after}, as set entries. */
    private List<TimelineStore.Entry> recentPosts(List<Long> authors, KeysetCursor after, int limit) {
        JdbcClient.StatementSpec statement = jdbc.sql("""
                SELECT id FROM posts WHERE author_id IN (:authors) AND status = 'PUBLISHED'%s
                ORDER BY id DESC LIMIT :limit""".formatted(after == null ? "" : " AND id < :after"))
                .param("authors", authors)
                .param("limit", limit);
        if (after != null) {
            statement = statement.param("after", after.id());
        }
        return statement.query(Long.class).list().stream()
                .map(id -> new TimelineStore.Entry(id, PostIds.epochMillis(id)))
                .toList();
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

    /** Ids that hydrate to nothing: unfollowed authors (timeline) or deleted posts (any set). */
    private void cleanUp(long readerId, List<Long> pulled, List<Long> dropped) {
        if (dropped.isEmpty()) {
            return;
        }
        meters.counter("feed.lazy.cleanup").increment(dropped.size());
        try {
            redis(() -> {
                store.remove(readerId, dropped);
                if (pulled.size() <= MAX_CACHED_PULL_AUTHORS) {
                    pulled.forEach(author -> authorPosts.remove(author, dropped));
                }
                return null;
            });
        } catch (TimelineUnavailable ignored) {
            // The page is already filtered. A missed cleanup is retried on the next read.
        }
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

    /**
     * The reader's own unpublished posts in the range the caches covered: strictly after
     * {@code cursor} and strictly newer than {@code coveredTo}. Older ones come with the naive tail.
     */
    private List<PostHydrator.PostRow> ownUnpublished(long readerId, KeysetCursor cursor, KeysetCursor coveredTo) {
        if (coveredTo == null || coveredTo.equals(cursor)) {
            return List.of();
        }
        JdbcClient.StatementSpec statement = jdbc.sql("""
                SELECT %s FROM posts
                WHERE author_id = :viewer AND status <> 'PUBLISHED' AND id > :covered%s
                ORDER BY id DESC""".formatted(PostHydrator.COLUMNS, cursor == null ? "" : " AND id < :after"))
                .param("viewer", readerId)
                .param("covered", coveredTo.id());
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

    private record Merged(List<PostHydrator.PostRow> rows, KeysetCursor coveredTo) {
    }
}
