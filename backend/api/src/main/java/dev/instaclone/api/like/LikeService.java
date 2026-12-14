package dev.instaclone.api.like;

import dev.instaclone.api.post.PostHydrator;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.common.likes.LikeCounterBuffer;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Idempotent like and unlike. The like row is written synchronously, so the liker's state is
 * right on the next read; the count moves only when a row was really inserted or deleted.
 *
 * <p>Buffered (default): after the like transaction commits, the +1/-1 goes to the Valkey buffer
 * and the worker applies it to {@code posts.like_count} within seconds, so a popular post's row is
 * not locked by every like. If Valkey fails, the count is updated in Postgres right away instead
 * ({@code likes.buffer.fallback}). The response's count adds the buffered changes, so the liker
 * sees their own like counted. With {@code app.likes.buffered=false} the count is updated in the
 * like transaction, as before.
 */
@Service
public class LikeService {

    private static final Logger log = LoggerFactory.getLogger(LikeService.class);

    private final JdbcClient jdbc;
    private final Clock clock;
    private final LikeCounterBuffer buffer;
    private final LikeProperties properties;
    private final TransactionTemplate separateTransaction;
    private final Counter fallbacks;

    public LikeService(JdbcClient jdbc, Clock clock, LikeCounterBuffer buffer, LikeProperties properties,
            PlatformTransactionManager transactions, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.buffer = buffer;
        this.properties = properties;
        this.separateTransaction = new TransactionTemplate(transactions);
        this.separateTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.fallbacks = Counter.builder("likes.buffer.fallback")
                .description("Like-count changes applied directly because the buffer was unavailable")
                .register(meters);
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
        return new LikeState(true, count(postId, inserted == 1 ? 1 : 0));
    }

    @Transactional
    public LikeState unlike(long userId, long postId) {
        requireVisiblePost(userId, postId);
        int deleted = jdbc.sql("DELETE FROM post_likes WHERE post_id = :post AND user_id = :user")
                .param("post", postId)
                .param("user", userId)
                .update();
        return new LikeState(false, count(postId, deleted == 1 ? -1 : 0));
    }

    /** Applies {@code delta} (unless 0) and returns the count to show. */
    private long count(long postId, int delta) {
        if (!properties.buffered()) {
            return delta == 0 ? likeCount(postId) : adjust(postId, delta);
        }
        long shown = likeCount(postId) + pendingOrZero(postId) + delta;
        if (delta != 0) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    bufferOrApply(postId, delta);
                }
            });
        }
        return Math.max(shown, 0);
    }

    /**
     * After the like row committed: buffer the change, or apply it directly when Valkey fails. The
     * direct update needs its own transaction: the committed one's connection is still bound here.
     */
    private void bufferOrApply(long postId, int delta) {
        try {
            buffer.record(postId, delta, clock.millis());
        } catch (RuntimeException e) {
            fallbacks.increment();
            log.warn("like buffer unavailable, updating post {} directly: {}", postId, e.toString());
            separateTransaction.executeWithoutResult(status -> jdbc.sql(
                            "UPDATE posts SET like_count = GREATEST(like_count + :delta, 0) WHERE id = :id")
                    .param("delta", delta)
                    .param("id", postId)
                    .update());
        }
    }

    private long pendingOrZero(long postId) {
        try {
            return buffer.pending(postId);
        } catch (RuntimeException e) {
            return 0;
        }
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
