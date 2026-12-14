package dev.instaclone.common.feed;

import dev.instaclone.common.page.KeysetCursor;
import java.util.Collection;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Recent published posts of each pull author (high-follower account) in {@code ap:<authorId>}:
 * the same encoding and cap as timelines, no TTL (there are few such keys). Their posts are not
 * fanned out; readers merge these sets into their feed instead. A cache: missing means rebuild.
 *
 * <p>A set rebuilt from fewer than {@link TimelineStore#CAP} posts keeps its sentinel until it
 * overflows, so a present sentinel means the set holds every published post of the author.
 */
@Component
public class AuthorPostsStore {

    private final TimelineStore sets;

    public AuthorPostsStore(TimelineStore sets) {
        this.sets = sets;
    }

    public static String key(long authorId) {
        return "ap:" + authorId;
    }

    public boolean exists(long authorId) {
        return sets.existsAt(key(authorId));
    }

    /** True when nothing was trimmed since the rebuild: the set holds all of the author's posts. */
    public boolean isComplete(long authorId) {
        return sets.hasSentinelAt(key(authorId));
    }

    /** Rebuild: the sentinel first (so concurrent inserts land), then the newest posts. */
    public void rebuild(long authorId, List<Long> newestPostIds) {
        sets.createSentinelAt(key(authorId));
        sets.bulkAddAt(key(authorId), newestPostIds, null);
    }

    public boolean insertIfExists(long authorId, long postId) {
        return sets.insertIfExistsAt(key(authorId), postId);
    }

    public void remove(long authorId, Collection<Long> postIds) {
        sets.removeAt(key(authorId), postIds);
    }

    public void delete(long authorId) {
        sets.deleteAt(key(authorId));
    }

    /** Entries strictly older than {@code cursor}, newest first; the sentinel is never returned. */
    public List<TimelineStore.Entry> slice(long authorId, KeysetCursor cursor, int limit) {
        return sets.sliceAt(key(authorId), cursor, limit, null);
    }
}
