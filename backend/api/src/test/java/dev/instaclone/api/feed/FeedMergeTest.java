package dev.instaclone.api.feed;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.feed.TimelineStore;
import dev.instaclone.common.page.KeysetCursor;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

class FeedMergeTest {

    @Test
    void interleavesSourcesNewestFirstAndTiesBreakByIdDescending() {
        // Scores (ms) shared across sources: ties must sort by id.
        Source timeline = Source.cache(entry(10, 1000), entry(7, 990), entry(4, 990));
        Source pull = Source.complete(entry(9, 1000), entry(6, 990), entry(1, 980));

        FeedMerge.Window window = FeedMerge.next(List.of(timeline, pull), null, 10);

        // The timeline cache ran short at (4, 990), so nothing older than it is taken yet.
        assertThat(ids(window)).containsExactly(10L, 9L, 7L, 6L, 4L);
        assertThat(window.next()).isEqualTo(FeedMerge.Next.CACHE_ENDED);
    }

    @Test
    void aPostInBothSourcesIsReturnedOnce() {
        Source timeline = Source.complete(entry(5, 50), entry(3, 30));
        Source pull = Source.complete(entry(5, 50), entry(4, 40));

        FeedMerge.Window window = FeedMerge.next(List.of(timeline, pull), null, 10);

        assertThat(ids(window)).containsExactly(5L, 4L, 3L);
        assertThat(window.next()).isEqualTo(FeedMerge.Next.DONE);
    }

    @Test
    void aFullReadLimitsTheWindowSoNothingOlderIsSkipped() {
        // The pull source returns 2 of its 4 entries; timeline entries below its last must wait.
        Source timeline = Source.complete(entry(8, 80), entry(2, 20));
        Source pull = Source.complete(entry(7, 70), entry(6, 60), entry(5, 50), entry(4, 40));

        FeedMerge.Window first = FeedMerge.next(List.of(timeline, pull), null, 2);
        assertThat(ids(first)).containsExactly(8L, 7L, 6L);
        assertThat(first.next()).isEqualTo(FeedMerge.Next.MORE);

        FeedMerge.Window second = FeedMerge.next(List.of(timeline, pull), new KeysetCursor(60, 6), 2);
        assertThat(ids(second)).containsExactly(5L, 4L);
        assertThat(second.next()).isEqualTo(FeedMerge.Next.MORE);

        FeedMerge.Window third = FeedMerge.next(List.of(timeline, pull), new KeysetCursor(40, 4), 2);
        assertThat(ids(third)).containsExactly(2L);
        assertThat(third.next()).isEqualTo(FeedMerge.Next.DONE);
    }

    @Test
    void walkingWindowsReturnsTheUnionExactlyOnceInOrder() {
        Source a = Source.complete(LongStream.of(30, 27, 24, 21, 18, 15, 12, 9, 6, 3).mapToObj(id -> entry(id, id)).toArray(
                TimelineStore.Entry[]::new));
        Source b = Source.complete(LongStream.of(29, 26, 23, 20, 17, 14).mapToObj(id -> entry(id, id)).toArray(
                TimelineStore.Entry[]::new));
        Source c = Source.complete(LongStream.of(28, 21, 13, 2).mapToObj(id -> entry(id, id)).toArray(
                TimelineStore.Entry[]::new));
        List<Long> seen = new ArrayList<>();
        KeysetCursor position = null;
        for (int round = 0; round < 50; round++) {
            FeedMerge.Window window = FeedMerge.next(List.of(a, b, c), position, 3);
            for (TimelineStore.Entry entry : window.entries()) {
                seen.add(entry.postId());
                position = new KeysetCursor(entry.score(), entry.postId());
            }
            if (window.next() == FeedMerge.Next.DONE) {
                break;
            }
        }

        assertThat(seen).containsExactly(30L, 29L, 28L, 27L, 26L, 24L, 23L, 21L, 20L, 18L, 17L, 15L, 14L, 13L, 12L, 9L,
                6L, 3L, 2L);
    }

    @Test
    void anEmptyCacheAllowsNothingAndHandsOverToPostgres() {
        Source timeline = Source.cache();
        Source pull = Source.complete(entry(3, 30));

        FeedMerge.Window window = FeedMerge.next(List.of(timeline, pull), null, 5);

        assertThat(window.entries()).isEmpty();
        assertThat(window.next()).isEqualTo(FeedMerge.Next.CACHE_ENDED);
    }

    private static TimelineStore.Entry entry(long id, long score) {
        return new TimelineStore.Entry(id, score);
    }

    private static List<Long> ids(FeedMerge.Window window) {
        return window.entries().stream().map(TimelineStore.Entry::postId).toList();
    }

    /** Newest-first entries; {@code complete}: whether running short means nothing older exists. */
    record Source(List<TimelineStore.Entry> entries, boolean complete) implements FeedMerge.Source {

        static Source complete(TimelineStore.Entry... entries) {
            return new Source(List.of(entries), true);
        }

        static Source cache(TimelineStore.Entry... entries) {
            return new Source(List.of(entries), false);
        }

        @Override
        public List<TimelineStore.Entry> read(KeysetCursor after, int limit) {
            return entries.stream()
                    .filter(e -> after == null || e.score() < after.sortKey()
                            || (e.score() == after.sortKey() && e.postId() < after.id()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public boolean completeWhenShort() {
            return complete;
        }
    }
}
