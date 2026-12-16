package dev.instaclone.api.post;

import dev.instaclone.api.media.MediaImages;
import dev.instaclone.api.media.MediaService;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.common.account.CredentialRules;
import dev.instaclone.common.account.FieldError;
import dev.instaclone.common.id.IdGenerator;
import dev.instaclone.common.jobs.JobQueue;
import dev.instaclone.common.media.MediaJobs;
import dev.instaclone.common.page.KeysetCursor;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Posts: create (attach all media or nothing), read, hard delete, and the profile grid. A new post
 * is PROCESSING and visible to its author only; the worker processes its images and publishes it
 * ({@link dev.instaclone.common.media.PostPublisher}), which also counts it in
 * {@code users.post_count}.
 */
@Service
public class PostService {

    private final JdbcClient jdbc;
    private final MediaService mediaService;
    private final MediaImages images;
    private final PostHydrator hydrator;
    private final JobQueue jobs;
    private final IdGenerator ids;
    private final Clock clock;

    public PostService(JdbcClient jdbc, MediaService mediaService, MediaImages images, PostHydrator hydrator,
            JobQueue jobs, IdGenerator ids, Clock clock) {
        this.jdbc = jdbc;
        this.mediaService = mediaService;
        this.images = images;
        this.hydrator = hydrator;
        this.jobs = jobs;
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
        jdbc.sql("""
                INSERT INTO posts (id, author_id, caption, created_at, status)
                VALUES (:id, :author, :caption, :now, 'PROCESSING')""")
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
        jobs.enqueue(MediaJobs.PROCESS_POST_MEDIA, new MediaJobs.ProcessPostMedia(postId), MediaJobs.PROCESS_OPTIONS);
        return hydrator.hydrate(List.of(new PostHydrator.PostRow(postId, authorId, caption, now, 0, 0,
                        "PROCESSING", null)), authorId)
                .getFirst();
    }

    /** Not found unless the post is published or the viewer wrote it. */
    @Transactional(readOnly = true)
    public PostView get(long viewerId, long postId) {
        return hydrator.hydrate(jdbc.sql("SELECT " + PostHydrator.COLUMNS + " FROM posts WHERE id = :id AND "
                                + PostHydrator.VISIBLE_TO_VIEWER)
                        .param("id", postId)
                        .param("viewer", viewerId)
                        .query((rs, i) -> PostHydrator.row(rs))
                        .list(), viewerId)
                .stream()
                .findFirst()
                .orElseThrow(ApiProblem::postNotFound);
    }

    /**
     * Hard delete, in any state. Likes and comments go with the post (cascade); its media rows go
     * too (an image belongs to one post), and a cleanup job deletes their stored objects unless
     * another media row still uses them. Processing still running for the post publishes nothing.
     */
    @Transactional
    public void delete(long viewerId, long postId) {
        Ownership post = jdbc.sql("SELECT author_id, status FROM posts WHERE id = :id FOR UPDATE")
                .param("id", postId)
                .query((rs, i) -> new Ownership(rs.getLong("author_id"), rs.getString("status")))
                .optional()
                .orElseThrow(ApiProblem::postNotFound);
        if (post.authorId() != viewerId) {
            throw ApiProblem.notPostAuthor();
        }
        List<StoredMedia> media = jdbc.sql("""
                SELECT m.id, m.object_key, m.original_bucket, encode(m.content_sha256, 'hex') AS sha
                FROM post_media pm JOIN media m ON m.id = pm.media_id
                WHERE pm.post_id = :post""")
                .param("post", postId)
                .query((rs, i) -> new StoredMedia(rs.getLong("id"), rs.getString("object_key"),
                        rs.getString("original_bucket"), rs.getString("sha")))
                .list();
        jdbc.sql("DELETE FROM posts WHERE id = :id").param("id", postId).update();
        if (!media.isEmpty()) {
            jdbc.sql("DELETE FROM media WHERE id IN (:ids)")
                    .param("ids", media.stream().map(StoredMedia::id).toList())
                    .update();
            jobs.enqueue(MediaJobs.CLEANUP, new MediaJobs.Cleanup(
                    media.stream().map(m -> new MediaJobs.StoredObject(m.location(), m.objectKey())).toList(),
                    media.stream().map(StoredMedia::sha).filter(Objects::nonNull).distinct().toList()));
        }
        if ("PUBLISHED".equals(post.status())) {
            jdbc.sql("UPDATE users SET post_count = post_count - 1 WHERE id = :id").param("id", post.authorId()).update();
        }
    }

    /**
     * Newest first in one query: the first image and the image count of each post. Others see
     * published posts only; the author also sees their PROCESSING and FAILED posts.
     */
    @Transactional(readOnly = true)
    public GridPage grid(long viewerId, String rawUsername, KeysetCursor cursor, int limit) {
        long authorId = authorId(rawUsername);
        String after = cursor == null ? "" : " AND p.id < :after";
        JdbcClient.StatementSpec statement = jdbc.sql("""
                SELECT p.id, p.status, %s,
                       (SELECT count(*) FROM post_media pm WHERE pm.post_id = p.id) AS media_count
                FROM posts p
                JOIN post_media first ON first.post_id = p.id AND first.position = 0
                JOIN media m ON m.id = first.media_id
                WHERE p.author_id = :author AND (p.status = 'PUBLISHED' OR p.author_id = :viewer)%s
                ORDER BY p.id DESC
                LIMIT :fetch""".formatted(MediaImages.COLUMNS, after))
                .param("author", authorId)
                .param("viewer", viewerId)
                .param("fetch", limit + 1);
        if (cursor != null) {
            statement = statement.param("after", cursor.id());
        }
        List<GridItem> rows = statement.query((rs, i) -> {
            MediaImages.Image image = images.read(rs);
            return new GridItem(Long.toString(rs.getLong("id")), image.urlAtLeast(GRID_TILE_WIDTH),
                    rs.getInt("media_count"), rs.getString("status"), image.blurhash());
        }).list();
        boolean hasMore = rows.size() > limit;
        List<GridItem> items = hasMore ? rows.subList(0, limit) : rows;
        String next = hasMore ? KeysetCursor.ofTsid(Long.parseLong(items.getLast().id())).encode() : null;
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

    /** Tiles are about a third of a 935 px wide grid; 640 covers them at pixel density 2. */
    public static final int GRID_TILE_WIDTH = 640;

    private record Ownership(long authorId, String status) {
    }

    private record StoredMedia(long id, String objectKey, String location, String sha) {
    }

    public record GridItem(String id, String thumbnailUrl, int mediaCount, String status, String blurhash) {
    }

    public record GridPage(List<GridItem> items, String nextCursor) {
    }
}
