package dev.instaclone.api.post;

import dev.instaclone.api.media.MediaProperties;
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
    public static final String COLUMNS = "id, author_id, caption, created_at, like_count";

    private final JdbcClient jdbc;
    private final MediaProperties media;

    public PostHydrator(JdbcClient jdbc, MediaProperties media) {
        this.jdbc = jdbc;
        this.media = media;
    }

    public List<PostView> hydrate(List<PostRow> posts, long viewerId) {
        if (posts.isEmpty()) {
            return List.of();
        }
        List<Long> postIds = posts.stream().map(PostRow::id).toList();
        Map<Long, PostView.Author> authors = authors(posts.stream().map(PostRow::authorId).distinct().toList());
        Map<Long, List<PostView.MediaRef>> mediaByPost = media(postIds);
        Set<Long> liked = likedBy(viewerId, postIds);
        return posts.stream()
                .map(post -> new PostView(Long.toString(post.id()), authors.get(post.authorId()), post.caption(),
                        mediaByPost.getOrDefault(post.id(), List.of()), post.createdAt(), post.likeCount(),
                        liked.contains(post.id())))
                .toList();
    }

    private Set<Long> likedBy(long viewerId, List<Long> postIds) {
        return new HashSet<>(jdbc.sql("SELECT post_id FROM post_likes WHERE user_id = :viewer AND post_id IN (:ids)")
                .param("viewer", viewerId)
                .param("ids", postIds)
                .query(Long.class)
                .list());
    }

    private Map<Long, PostView.Author> authors(List<Long> ids) {
        Map<Long, PostView.Author> result = new HashMap<>();
        jdbc.sql("SELECT id, username, display_name, avatar_media_id FROM users WHERE id IN (:ids)")
                .param("ids", ids)
                .query((rs, i) -> {
                    long id = rs.getLong("id");
                    Long avatar = (Long) rs.getObject("avatar_media_id");
                    result.put(id, new PostView.Author(Long.toString(id), rs.getString("username"),
                            rs.getString("display_name"), avatar == null ? null : media.publicUrl(avatar)));
                    return id;
                })
                .list();
        return result;
    }

    private Map<Long, List<PostView.MediaRef>> media(List<Long> postIds) {
        Map<Long, List<PostView.MediaRef>> result = new HashMap<>();
        jdbc.sql("SELECT post_id, media_id FROM post_media WHERE post_id IN (:ids) ORDER BY post_id, position")
                .param("ids", postIds)
                .query((rs, i) -> {
                    long mediaId = rs.getLong("media_id");
                    result.computeIfAbsent(rs.getLong("post_id"), id -> new ArrayList<>())
                            .add(new PostView.MediaRef(Long.toString(mediaId), media.publicUrl(mediaId)));
                    return mediaId;
                })
                .list();
        return result;
    }

    /** Maps {@link #COLUMNS}. */
    public static PostRow row(ResultSet rs) throws SQLException {
        return new PostRow(rs.getLong("id"), rs.getLong("author_id"), rs.getString("caption"),
                rs.getTimestamp("created_at").toInstant(), rs.getLong("like_count"));
    }

    public record PostRow(long id, long authorId, String caption, Instant createdAt, long likeCount) {
    }
}
