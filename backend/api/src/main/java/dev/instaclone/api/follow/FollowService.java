package dev.instaclone.api.follow;

import dev.instaclone.api.feed.PullAuthors;
import dev.instaclone.api.media.MediaProperties;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.common.account.CredentialRules;
import dev.instaclone.common.feed.FeedJobs;
import dev.instaclone.common.jobs.JobQueue;
import dev.instaclone.common.page.KeysetCursor;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Follow graph writes and reads with plain SQL, because the important parts are SQL: lock order,
 * {@code ON CONFLICT DO NOTHING} and keyset pagination.
 *
 * <p>Counter invariant: {@code follower_count} / {@code following_count} change only in the same
 * transaction that actually inserted or deleted a {@code follows} row, so repeats and retries
 * never double count. The same transaction enqueues {@code feed.backfill}, which puts the
 * followee's recent posts into the follower's home timeline. After either change commits, the
 * follower's cached set of followed pull authors is dropped, so the next feed read sees it.
 */
@Service
public class FollowService {

    private final JdbcClient jdbc;
    private final JobQueue jobs;
    private final PullAuthors pullAuthors;
    private final MediaProperties media;

    public FollowService(JdbcClient jdbc, JobQueue jobs, PullAuthors pullAuthors, MediaProperties media) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.pullAuthors = pullAuthors;
        this.media = media;
    }

    @Transactional
    public FollowState follow(long viewerId, String targetUsername) {
        long targetId = targetId(targetUsername);
        if (targetId == viewerId) {
            throw ApiProblem.cannotFollowSelf();
        }
        lockInIdOrder(viewerId, targetId);
        int inserted = jdbc.sql("""
                INSERT INTO follows (follower_id, followee_id) VALUES (:viewer, :target)
                ON CONFLICT DO NOTHING""")
                .param("viewer", viewerId)
                .param("target", targetId)
                .update();
        if (inserted == 1) {
            adjustCounts(viewerId, targetId, 1);
            jobs.enqueue(FeedJobs.BACKFILL, new FeedJobs.Backfill(viewerId, targetId));
            forgetPullAuthorsAfterCommit(viewerId);
        }
        return new FollowState(true, followerCount(targetId));
    }

    @Transactional
    public FollowState unfollow(long viewerId, String targetUsername) {
        long targetId = targetId(targetUsername);
        if (targetId == viewerId) {
            return new FollowState(false, followerCount(targetId));
        }
        lockInIdOrder(viewerId, targetId);
        int deleted = jdbc.sql("DELETE FROM follows WHERE follower_id = :viewer AND followee_id = :target")
                .param("viewer", viewerId)
                .param("target", targetId)
                .update();
        if (deleted == 1) {
            adjustCounts(viewerId, targetId, -1);
            forgetPullAuthorsAfterCommit(viewerId);
        }
        return new FollowState(false, followerCount(targetId));
    }

    @Transactional(readOnly = true)
    public Page followers(long viewerId, String username, KeysetCursor cursor, int limit) {
        return list(viewerId, targetId(username), cursor, limit, "followee_id", "follower_id");
    }

    @Transactional(readOnly = true)
    public Page following(long viewerId, String username, KeysetCursor cursor, int limit) {
        return list(viewerId, targetId(username), cursor, limit, "follower_id", "followee_id");
    }

    /** One query for a whole page: which of {@code userIds} the viewer follows. */
    public Set<Long> followedAmong(long viewerId, Collection<Long> userIds) {
        if (userIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("SELECT followee_id FROM follows WHERE follower_id = :viewer AND followee_id IN (:ids)")
                .param("viewer", viewerId)
                .param("ids", userIds)
                .query(Long.class)
                .list());
    }

    public boolean follows(long viewerId, long targetId) {
        return viewerId != targetId && jdbc.sql(
                        "SELECT EXISTS (SELECT 1 FROM follows WHERE follower_id = :viewer AND followee_id = :target)")
                .param("viewer", viewerId)
                .param("target", targetId)
                .query(Boolean.class)
                .single();
    }

    /**
     * Keyset page over the follows of one user. {@code ownerColumn} is the side the list belongs
     * to, {@code otherColumn} the users listed. Fetches {@code limit + 1} rows to know whether a
     * next page exists. Both column names are constants from this class, never user input.
     */
    private Page list(long viewerId, long ownerId, KeysetCursor cursor, int limit, String ownerColumn, String otherColumn) {
        String after = cursor == null ? "" : " AND (f.created_at, f.%s) < (:after_time, :after_id)".formatted(otherColumn);
        JdbcClient.StatementSpec statement = jdbc.sql("""
                SELECT u.id, u.username, u.display_name, m.object_key AS avatar_key, f.created_at
                FROM follows f JOIN users u ON u.id = f.%2$s
                LEFT JOIN media m ON m.id = u.avatar_media_id
                WHERE f.%1$s = :owner%3$s
                ORDER BY f.created_at DESC, f.%2$s DESC
                LIMIT :fetch""".formatted(ownerColumn, otherColumn, after))
                .param("owner", ownerId)
                .param("fetch", limit + 1);
        if (cursor != null) {
            statement = statement
                    .param("after_time", OffsetDateTime.ofInstant(Instant.EPOCH.plus(cursor.sortKey(), ChronoUnit.MICROS), ZoneOffset.UTC))
                    .param("after_id", cursor.id());
        }
        List<Row> rows = statement.query((rs, i) -> new Row(rs.getLong("id"), rs.getString("username"),
                rs.getString("display_name"), media.publicUrlOrNull(rs.getString("avatar_key")),
                rs.getObject("created_at", OffsetDateTime.class).toInstant())).list();

        boolean hasMore = rows.size() > limit;
        List<Row> page = hasMore ? rows.subList(0, limit) : rows;
        Set<Long> followed = followedAmong(viewerId, page.stream().map(Row::id).toList());
        List<FollowEntry> items = page.stream()
                .map(row -> new FollowEntry(row.id(), row.username(), row.displayName(), row.avatarUrl(),
                        followed.contains(row.id())))
                .toList();
        String nextCursor = null;
        if (hasMore) {
            Row last = page.getLast();
            nextCursor = new KeysetCursor(ChronoUnit.MICROS.between(Instant.EPOCH, last.followedAt()), last.id()).encode();
        }
        return new Page(items, nextCursor);
    }

    private long targetId(String rawUsername) {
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

    /** Always locks the two user rows in ascending id order, so mutual concurrent follows cannot deadlock. */
    private void lockInIdOrder(long a, long b) {
        jdbc.sql("SELECT id FROM users WHERE id IN (:a, :b) ORDER BY id FOR UPDATE")
                .param("a", a)
                .param("b", b)
                .query(Long.class)
                .list();
    }

    /**
     * After commit, so a read in between cannot cache the old set again. A Valkey failure only
     * delays the change by the cache's 60 s.
     */
    private void forgetPullAuthorsAfterCommit(long followerId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    pullAuthors.forget(followerId);
                } catch (RuntimeException ignored) {
                    // The entry expires on its own.
                }
            }
        });
    }

    private void adjustCounts(long followerId, long followeeId, int delta) {
        jdbc.sql("UPDATE users SET following_count = following_count + :delta WHERE id = :id")
                .param("delta", delta).param("id", followerId).update();
        jdbc.sql("UPDATE users SET follower_count = follower_count + :delta WHERE id = :id")
                .param("delta", delta).param("id", followeeId).update();
    }

    private int followerCount(long userId) {
        return jdbc.sql("SELECT follower_count FROM users WHERE id = :id").param("id", userId).query(Integer.class).single();
    }

    private record Row(long id, String username, String displayName, String avatarUrl, Instant followedAt) {
    }

    public record FollowState(boolean following, int followerCount) {
    }

    public record FollowEntry(long id, String username, String displayName, String avatarUrl, boolean followedByMe) {
    }

    public record Page(List<FollowEntry> items, String nextCursor) {
    }
}
