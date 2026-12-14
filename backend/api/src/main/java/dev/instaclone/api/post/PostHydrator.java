package dev.instaclone.api.post;

import dev.instaclone.api.media.MediaImages;
import dev.instaclone.api.profile.UserSummary;
import dev.instaclone.api.profile.UserSummaryLoader;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Turns post rows into full {@link PostView}s for any number of posts with a constant number of
 * queries (authors, media, the viewer's likes: one each), so the single post page and later the
 * feed share one representation without N+1. Counters come from the post row itself.
 */
@Component
public class PostHydrator {

    /** The columns {@link #row} maps; every post query selects them. */
    public static final String COLUMNS =
            "id, author_id, caption, created_at, like_count, comment_count, status, failure_reason";

    /**
     * Who may see a post (in a query over {@code posts} with the reader bound as {@code :viewer}):
     * everyone once it is PUBLISHED, its author always.
     */
    public static final String VISIBLE_TO_VIEWER = "(status = 'PUBLISHED' OR author_id = :viewer)";

    private final JdbcClient jdbc;
    private final MediaImages images;
    private final UserSummaryLoader users;

    public PostHydrator(JdbcClient jdbc, MediaImages images, UserSummaryLoader users) {
        this.jdbc = jdbc;
        this.images = images;
        this.users = users;
    }

    public List<PostView> hydrate(List<PostRow> posts, long viewerId) {
        if (posts.isEmpty()) {
            return List.of();
        }
        List<Long> postIds = posts.stream().map(PostRow::id).toList();
        Map<Long, UserSummary> authors = users.load(posts.stream().map(PostRow::authorId).distinct().toList());
        Map<Long, List<PostView.MediaRef>> mediaByPost = media(postIds);
        Set<Long> liked = likedBy(viewerId, postIds);
        return posts.stream()
                .map(post -> new PostView(Long.toString(post.id()), authors.get(post.authorId()), post.caption(),
                        mediaByPost.getOrDefault(post.id(), List.of()), post.createdAt(), post.likeCount(),
                        liked.contains(post.id()), post.commentCount(), post.status(), post.failureReason()))
                .toList();
    }

    private Set<Long> likedBy(long viewerId, List<Long> postIds) {
        return new HashSet<>(jdbc.sql("SELECT post_id FROM post_likes WHERE user_id = :viewer AND post_id IN (:ids)")
                .param("viewer", viewerId)
                .param("ids", postIds)
                .query(Long.class)
                .list());
    }

    private Map<Long, List<PostView.MediaRef>> media(List<Long> postIds) {
        Map<Long, List<PostView.MediaRef>> result = new HashMap<>();
        jdbc.sql("""
                SELECT pm.post_id, pm.media_id, %s
                FROM post_media pm JOIN media m ON m.id = pm.media_id
                WHERE pm.post_id IN (:ids)
                ORDER BY pm.post_id, pm.position""".formatted(MediaImages.COLUMNS))
                .param("ids", postIds)
                .query((rs, i) -> {
                    long mediaId = rs.getLong("media_id");
                    result.computeIfAbsent(rs.getLong("post_id"), id -> new ArrayList<>())
                            .add(PostView.MediaRef.of(mediaId, images.read(rs)));
                    return mediaId;
                })
                .list();
        return result;
    }

    /** Maps {@link #COLUMNS}. */
    public static PostRow row(ResultSet rs) throws SQLException {
        return new PostRow(rs.getLong("id"), rs.getLong("author_id"), rs.getString("caption"),
                rs.getTimestamp("created_at").toInstant(), rs.getLong("like_count"), rs.getLong("comment_count"),
                rs.getString("status"), rs.getString("failure_reason"));
    }

    public record PostRow(long id, long authorId, String caption, Instant createdAt, long likeCount,
            long commentCount, String status, String failureReason) {
    }
}
