package dev.instaclone.common.id;

import com.github.f4b6a3.tsid.Tsid;

/**
 * The creation time stored inside a post id. Timelines, rebuilds and feed cursors all order by
 * this and then by the id, which is the same total order as {@code ORDER BY id DESC}: two ids
 * minted in the same millisecond still sort by their id.
 */
public final class PostIds {

    private PostIds() {
    }

    /** Epoch milliseconds of the instant the id was generated. */
    public static long epochMillis(long id) {
        return Tsid.from(id).getUnixMilliseconds();
    }
}
