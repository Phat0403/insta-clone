package dev.instaclone.api.post;

import com.github.f4b6a3.tsid.Tsid;
import dev.instaclone.api.media.MediaProperties;
import dev.instaclone.api.media.MediaService;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.common.account.CredentialRules;
import dev.instaclone.common.account.FieldError;
import dev.instaclone.common.id.IdGenerator;
import dev.instaclone.common.page.KeysetCursor;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Posts: create (attach all media or nothing), read, hard delete, and the profile grid.
 * {@code users.post_count} changes in the same transaction as the post insert or delete.
 */
@Service
public class PostService {

    private final JdbcClient jdbc;
    private final MediaService mediaService;
    private final MediaProperties media;
    private final PostHydrator hydrator;
    private final IdGenerator ids;
    private final Clock clock;

    public PostService(JdbcClient jdbc, MediaService mediaService, MediaProperties media, PostHydrator hydrator,
            IdGenerator ids, Clock clock) {
        this.jdbc = jdbc;
        this.mediaService = mediaService;
        this.media = media;
        this.hydrator = hydrator;
        this.ids = ids;
        this.clock = clock;
    }

    @Transactional
    public PostView create(long authorId, List<Long> mediaIds, String rawCaption) {
        List<FieldError> errors = PostRules.check(mediaIds, rawCaption);
        if (!errors.isEmpty()) {
            throw ApiProblem.validation(errors);
        }
        String caption = rawCaption == null ? "" : rawCaption;
        long postId = ids.next();
        Instant now = clock.instant();
        jdbc.sql("INSERT INTO posts (id, author_id, caption, created_at) VALUES (:id, :author, :caption, :now)")
                .param("id", postId)
                .param("author", authorId)
                .param("caption", caption)
                .param("now", Timestamp.from(now))
                .update();
        mediaService.attachAll(authorId, mediaIds);
        for (int position = 0; position < mediaIds.size(); position++) {
            jdbc.sql("INSERT INTO post_media (post_id, media_id, position) VALUES (:post, :media, :position)")
                    .param("post", postId)
                    .param("media", mediaIds.get(position))
                    .param("position", position)
                    .update();
        }
        jdbc.sql("UPDATE users SET post_count = post_count + 1 WHERE id = :id").param("id", authorId).update();
        return hydrator.hydrate(List.of(new PostHydrator.PostRow(postId, authorId, caption, now, 0)), authorId)
                .getFirst();
    }

    @Transactional(readOnly = true)
    public PostView get(long viewerId, long postId) {
        return hydrator.hydrate(jdbc.sql("SELECT " + PostHydrator.COLUMNS + " FROM posts WHERE id = :id")
                        .param("id", postId)
                        .query((rs, i) -> PostHydrator.row(rs))
                        .list(), viewerId)
                .stream()
                .findFirst()
                .orElseThrow(ApiProblem::postNotFound);
    }

    /** Hard delete. Media are released for cleanup; likes and comments go with the post (cascade). */
    @Transactional
    public void delete(long viewerId, long postId) {
        Long authorId = jdbc.sql("SELECT author_id FROM posts WHERE id = :id FOR UPDATE")
                .param("id", postId)
                .query(Long.class)
                .optional()
                .orElseThrow(ApiProblem::postNotFound);
        if (authorId != viewerId) {
            throw ApiProblem.notPostAuthor();
        }
        mediaService.detachPost(postId);
        jdbc.sql("DELETE FROM posts WHERE id = :id").param("id", postId).update();
        jdbc.sql("UPDATE users SET post_count = post_count - 1 WHERE id = :id").param("id", authorId).update();
    }

    /** Newest first in one query: the first image and the image count of each post. */
    @Transactional(readOnly = true)
    public GridPage grid(String rawUsername, KeysetCursor cursor, int limit) {
        long authorId = authorId(rawUsername);
        String after = cursor == null ? "" : " AND p.id < :after";
        JdbcClient.StatementSpec statement = jdbc.sql("""
                SELECT p.id,
                       (SELECT pm.media_id FROM post_media pm WHERE pm.post_id = p.id AND pm.position = 0) AS first_media,
                       (SELECT count(*) FROM post_media pm WHERE pm.post_id = p.id) AS media_count
                FROM posts p
                WHERE p.author_id = :author%s
                ORDER BY p.id DESC
                LIMIT :fetch""".formatted(after))
                .param("author", authorId)
                .param("fetch", limit + 1);
        if (cursor != null) {
            statement = statement.param("after", cursor.id());
        }
        List<GridItem> rows = statement.query((rs, i) -> new GridItem(Long.toString(rs.getLong("id")),
                media.publicUrl(rs.getLong("first_media")), rs.getInt("media_count"))).list();
        boolean hasMore = rows.size() > limit;
        List<GridItem> items = hasMore ? rows.subList(0, limit) : rows;
        String next = null;
        if (hasMore) {
            long lastId = Long.parseLong(items.getLast().id());
            next = new KeysetCursor(Tsid.from(lastId).getUnixMilliseconds(), lastId).encode();
        }
        return new GridPage(items, next);
    }

    private long authorId(String rawUsername) {
        String username = CredentialRules.normalizeUsername(rawUsername);
        if (!CredentialRules.isWellFormedUsername(username)) {
            throw ApiProblem.userNotFound();
        }
        return jdbc.sql("SELECT id FROM users WHERE username = :username")
                .param("username", username)
                .query(Long.class)
                .optional()
                .orElseThrow(ApiProblem::userNotFound);
    }

    public record GridItem(String id, String thumbnailUrl, int mediaCount) {
    }

    public record GridPage(List<GridItem> items, String nextCursor) {
    }
}
