package dev.instaclone.api.feed;

import dev.instaclone.common.feed.TimelineStore;
import dev.instaclone.common.page.KeysetCursor;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * One window of a feed merged from several newest-first sources (the reader's timeline, each
 * followed pull author's recent posts). Every source is read with the same strict "after the
 * position" predicate and the same {@code (score desc, id desc)} order, so the merge is the
 * order-preserving union. Duplicates (a post pushed before its author became a pull author) are
 * kept once.
 *
 * <p>A source that returned a full read may hold older entries, and a cache that ran short may be
 * missing older posts (it was trimmed), so only entries at or above the newest such "last entry"
 * are consumed: nothing older can be skipped. A source that is known complete (it ran short and
 * nothing older exists) does not limit the window.
 */
final class FeedMerge {

    static final Comparator<TimelineStore.Entry> NEWEST_FIRST = Comparator
            .comparingLong(TimelineStore.Entry::score).reversed()
            .thenComparing(Comparator.comparingLong(TimelineStore.Entry::postId).reversed());

    private FeedMerge() {
    }

    interface Source {
        /** Up to {@code limit} entries strictly after {@code after} (null: from the newest), newest first. */
        List<TimelineStore.Entry> read(KeysetCursor after, int limit);

        /** Whether a short read means nothing older exists, rather than that a cache ran out. */
        boolean completeWhenShort();
    }

    /** What may follow the window. */
    enum Next {
        /** Read another window after the last entry. */
        MORE,
        /** A cache ran out: anything older must come from Postgres. */
        CACHE_ENDED,
        /** Every source is exhausted and complete. */
        DONE
    }

    /** {@code candidates}: entries read from all sources (merge cost). */
    record Window(List<TimelineStore.Entry> entries, int candidates, Next next) {
    }

    static Window next(List<Source> sources, KeysetCursor after, int fetch) {
        List<TimelineStore.Entry> all = new ArrayList<>();
        TimelineStore.Entry bound = null;
        Next boundKind = Next.DONE;
        for (Source source : sources) {
            List<TimelineStore.Entry> read = source.read(after, fetch);
            all.addAll(read);
            Next kind;
            if (read.size() >= fetch) {
                kind = Next.MORE;
            } else if (!source.completeWhenShort()) {
                kind = Next.CACHE_ENDED;
            } else {
                continue;
            }
            // An empty incomplete source allows nothing past the position itself.
            TimelineStore.Entry last = read.isEmpty() ? position(after) : read.getLast();
            int order = bound == null ? -1 : NEWEST_FIRST.compare(last, bound);
            if (order < 0 || (order == 0 && kind == Next.CACHE_ENDED)) {
                bound = last;
                boundKind = kind;
            }
        }
        all.sort(NEWEST_FIRST);
        List<TimelineStore.Entry> entries = new ArrayList<>(all.size());
        Set<Long> seen = new HashSet<>();
        for (TimelineStore.Entry entry : all) {
            if (bound != null && NEWEST_FIRST.compare(entry, bound) > 0) {
                break;
            }
            if (seen.add(entry.postId())) {
                entries.add(entry);
            }
        }
        return new Window(entries, all.size(), boundKind);
    }

    /** The position as an entry; the very top when reading from the start. */
    private static TimelineStore.Entry position(KeysetCursor after) {
        return after == null
                ? new TimelineStore.Entry(Long.MAX_VALUE, Long.MAX_VALUE)
                : new TimelineStore.Entry(after.id(), after.sortKey());
    }
}
