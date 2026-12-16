package dev.instaclone.api.message;

import dev.instaclone.api.media.MediaImages;
import dev.instaclone.api.post.PostService;
import dev.instaclone.api.profile.UserSummary;
import dev.instaclone.api.profile.UserSummaryLoader;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Message rows to {@link MessageView}s with a constant number of queries: shared posts (published
 * only, with their first image) in one query and their authors in one more.
 */
@Component
public class MessageHydrator {

    /** The columns {@link #row} maps, from a {@code messages} table. */
    public static final String COLUMNS = "id, conversation_id, sender_id, client_message_id, kind, text, post_id, created_at";

    private final JdbcClient jdbc;
    private final MediaImages images;
    private final UserSummaryLoader users;

    public MessageHydrator(JdbcClient jdbc, MediaImages images, UserSummaryLoader users) {
        this.jdbc = jdbc;
        this.images = images;
        this.users = users;
    }

    public List<MessageView> hydrate(List<MessageRow> rows) {
        List<Long> postIds = rows.stream().map(MessageRow::postId).filter(Objects::nonNull).distinct().toList();
        Map<Long, MessageView.SharedPost> posts = posts(postIds);
        return rows.stream()
                .map(row -> new MessageView(Long.toString(row.id()), Long.toString(row.conversationId()),
                        Long.toString(row.senderId()), row.clientMessageId().toString(), row.kind(), row.text(),
                        row.postId() == null ? null : posts.get(row.postId()), row.createdAt()))
                .toList();
    }

    public MessageView hydrate(MessageRow row) {
        return hydrate(List.of(row)).getFirst();
    }

    private Map<Long, MessageView.SharedPost> posts(List<Long> postIds) {
        if (postIds.isEmpty()) {
            return Map.of();
        }
        record PostCard(long id, long authorId, String caption, String thumbnailUrl) {
        }
        List<PostCard> cards = jdbc.sql("""
                SELECT p.id, p.author_id, p.caption, %s
                FROM posts p
                JOIN post_media first ON first.post_id = p.id AND first.position = 0
                JOIN media m ON m.id = first.media_id
                WHERE p.id IN (:ids) AND p.status = 'PUBLISHED'""".formatted(MediaImages.COLUMNS))
                .param("ids", postIds)
                .query((rs, i) -> new PostCard(rs.getLong("id"), rs.getLong("author_id"), rs.getString("caption"),
                        images.read(rs).urlAtLeast(PostService.GRID_TILE_WIDTH)))
                .list();
        Map<Long, UserSummary> authors = users.load(cards.stream().map(PostCard::authorId).distinct().toList());
        Map<Long, MessageView.SharedPost> result = new HashMap<>();
        for (PostCard card : cards) {
            result.put(card.id(), new MessageView.SharedPost(Long.toString(card.id()), authors.get(card.authorId()),
                    card.thumbnailUrl(), card.caption().isEmpty() ? null : card.caption()));
        }
        return result;
    }

    /** Maps {@link #COLUMNS}. */
    public static MessageRow row(ResultSet rs) throws SQLException {
        return new MessageRow(rs.getLong("id"), rs.getLong("conversation_id"), rs.getLong("sender_id"),
                rs.getObject("client_message_id", UUID.class), rs.getString("kind"), rs.getString("text"),
                (Long) rs.getObject("post_id"), rs.getTimestamp("created_at").toInstant());
    }

    public record MessageRow(long id, long conversationId, long senderId, UUID clientMessageId, String kind,
            String text, Long postId, Instant createdAt) {
    }
}
