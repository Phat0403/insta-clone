package dev.instaclone.api.like;

import dev.instaclone.api.post.PostHydrator;
import dev.instaclone.api.web.ApiProblem;
import java.sql.Timestamp;
import java.time.Clock;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Idempotent like and unlike. The counter only moves when a like row was really inserted or
 * deleted, in the same transaction, so it always equals the number of like rows. Concurrent
 * likers of one post queue on the post row's lock taken by the counter update.
 */
@Service
public class LikeService {

    private final JdbcClient jdbc;
    private final Clock clock;

    public LikeService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional
    public LikeState like(long userId, long postId) {
        requireVisiblePost(userId, postId);
        int inserted;
        try {
            inserted = jdbc.sql("""
                    INSERT INTO post_likes (post_id, user_id, created_at) VALUES (:post, :user, :now)
                    ON CONFLICT DO NOTHING""")
                    .param("post", postId)
                    .param("user", userId)
                    .param("now", Timestamp.from(clock.instant()))
                    .update();
        } catch (DataIntegrityViolationException e) {
            // The post was deleted after the existence check.
            throw ApiProblem.postNotFound();
        }
        return new LikeState(true, inserted == 1 ? adjust(postId, 1) : likeCount(postId));
    }

    @Transactional
    public LikeState unlike(long userId, long postId) {
        requireVisiblePost(userId, postId);
        int deleted = jdbc.sql("DELETE FROM post_likes WHERE post_id = :post AND user_id = :user")
                .param("post", postId)
                .param("user", userId)
                .update();
        return new LikeState(false, deleted == 1 ? adjust(postId, -1) : likeCount(postId));
    }

    /** Unpublished posts are the author's alone: nobody else can like them. */
    private void requireVisiblePost(long viewerId, long postId) {
        jdbc.sql("SELECT 1 FROM posts WHERE id = :id AND " + PostHydrator.VISIBLE_TO_VIEWER)
                .param("id", postId)
                .param("viewer", viewerId)
                .query(Integer.class)
                .optional()
                .orElseThrow(ApiProblem::postNotFound);
    }

    private long adjust(long postId, int delta) {
        return jdbc.sql("UPDATE posts SET like_count = like_count + :delta WHERE id = :id RETURNING like_count")
                .param("delta", delta)
                .param("id", postId)
                .query(Long.class)
                .optional()
                .orElseThrow(ApiProblem::postNotFound);
    }

    private long likeCount(long postId) {
        return jdbc.sql("SELECT like_count FROM posts WHERE id = :id")
                .param("id", postId)
                .query(Long.class)
                .optional()
                .orElseThrow(ApiProblem::postNotFound);
    }

    public record LikeState(boolean liked, long likeCount) {
    }
}
