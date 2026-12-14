package dev.instaclone.api.comment;

import dev.instaclone.api.post.PostHydrator;
import dev.instaclone.api.profile.UserSummary;
import dev.instaclone.api.profile.UserSummaryLoader;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.common.account.FieldError;
import dev.instaclone.common.id.IdGenerator;
import dev.instaclone.common.page.KeysetCursor;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Flat comments. {@code posts.comment_count} moves in the same transaction as the comment insert
 * or delete; deleting a post cascades its comments (and the counter goes with the row).
 */
@Service
public class CommentService {

    public static final int MAX_LENGTH = 500;

    private final JdbcClient jdbc;
    private final UserSummaryLoader users;
    private final IdGenerator ids;
    private final Clock clock;

    public CommentService(JdbcClient jdbc, UserSummaryLoader users, IdGenerator ids, Clock clock) {
        this.jdbc = jdbc;
        this.users = users;
        this.ids = ids;
        this.clock = clock;
    }

    /** Trimmed text if it has 1 to 500 characters (code points); otherwise a 400 naming the field. */
    static String validText(String raw) {
        String text = raw == null ? "" : raw.strip();
        if (text.isEmpty()) {
            throw ApiProblem.validation(List.of(new FieldError("text", "Write something first")));
        }
        if (text.codePointCount(0, text.length()) > MAX_LENGTH) {
            throw ApiProblem.validation(List.of(
                    new FieldError("text", "Comments can be at most %d characters".formatted(MAX_LENGTH))));
        }
        return text;
    }

    @Transactional
    public CommentView add(long authorId, long postId, String rawText) {
        String text = validText(rawText);
        requireVisiblePost(authorId, postId);
        long id = ids.next();
        Instant now = clock.instant();
        try {
            jdbc.sql("""
                    INSERT INTO comments (id, post_id, author_id, text, created_at)
                    VALUES (:id, :post, :author, :text, :now)""")
                    .param("id", id)
                    .param("post", postId)
                    .param("author", authorId)
                    .param("text", text)
                    .param("now", Timestamp.from(now))
                    .update();
        } catch (DataIntegrityViolationException e) {
            // The post was deleted after the existence check.
            throw ApiProblem.postNotFound();
        }
        jdbc.sql("UPDATE posts SET comment_count = comment_count + 1 WHERE id = :id").param("id", postId).update();
        return hydrate(List.of(new CommentRow(id, postId, authorId, text, now))).getFirst();
    }

    @Transactional(readOnly = true)
    public CommentPage list(long viewerId, long postId, KeysetCursor cursor, int limit) {
        requireVisiblePost(viewerId, postId);
        String after = cursor == null ? "" : " AND id < :after";
        JdbcClient.StatementSpec statement = jdbc.sql("""
                SELECT id, post_id, author_id, text, created_at FROM comments
                WHERE post_id = :post%s
                ORDER BY id DESC
                LIMIT :fetch""".formatted(after))
                .param("post", postId)
                .param("fetch", limit + 1);
        if (cursor != null) {
            statement = statement.param("after", cursor.id());
        }
        List<CommentRow> rows = statement.query((rs, i) -> new CommentRow(rs.getLong("id"), rs.getLong("post_id"),
                rs.getLong("author_id"), rs.getString("text"), rs.getTimestamp("created_at").toInstant())).list();
        boolean hasMore = rows.size() > limit;
        List<CommentRow> page = hasMore ? rows.subList(0, limit) : rows;
        String next = hasMore ? KeysetCursor.ofTsid(page.getLast().id()).encode() : null;
        return new CommentPage(hydrate(page), next);
    }

    /** The comment's author and the post's author may delete; anyone else gets 403. */
    @Transactional
    public void delete(long viewerId, long commentId) {
        Ownership owners = jdbc.sql("""
                SELECT c.post_id, c.author_id, p.author_id AS post_author_id
                FROM comments c JOIN posts p ON p.id = c.post_id
                WHERE c.id = :id
                FOR UPDATE OF c""")
                .param("id", commentId)
                .query((rs, i) -> new Ownership(rs.getLong("post_id"), rs.getLong("author_id"),
                        rs.getLong("post_author_id")))
                .optional()
                .orElseThrow(ApiProblem::commentNotFound);
        if (viewerId != owners.commentAuthorId() && viewerId != owners.postAuthorId()) {
            throw ApiProblem.cannotDeleteComment();
        }
        jdbc.sql("DELETE FROM comments WHERE id = :id").param("id", commentId).update();
        jdbc.sql("UPDATE posts SET comment_count = comment_count - 1 WHERE id = :id")
                .param("id", owners.postId())
                .update();
    }

    /** Unpublished posts are the author's alone: nobody else can read or add comments. */
    private void requireVisiblePost(long viewerId, long postId) {
        jdbc.sql("SELECT 1 FROM posts WHERE id = :id AND " + PostHydrator.VISIBLE_TO_VIEWER)
                .param("id", postId)
                .param("viewer", viewerId)
                .query(Integer.class)
                .optional()
                .orElseThrow(ApiProblem::postNotFound);
    }

    private List<CommentView> hydrate(List<CommentRow> rows) {
        Map<Long, UserSummary> authors = users.load(rows.stream().map(CommentRow::authorId).distinct().toList());
        return rows.stream()
                .map(row -> new CommentView(Long.toString(row.id()), Long.toString(row.postId()),
                        authors.get(row.authorId()), row.text(), row.createdAt()))
                .toList();
    }

    private record CommentRow(long id, long postId, long authorId, String text, Instant createdAt) {
    }

    private record Ownership(long postId, long commentAuthorId, long postAuthorId) {
    }

    public record CommentPage(List<CommentView> items, String nextCursor) {
    }
}
