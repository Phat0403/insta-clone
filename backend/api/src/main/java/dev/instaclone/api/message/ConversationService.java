package dev.instaclone.api.message;

import dev.instaclone.api.profile.UserSummary;
import dev.instaclone.api.profile.UserSummaryLoader;
import dev.instaclone.api.realtime.RealtimeEvents;
import dev.instaclone.api.realtime.RealtimePublisher;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.common.account.CredentialRules;
import dev.instaclone.common.account.FieldError;
import dev.instaclone.common.id.IdGenerator;
import dev.instaclone.common.page.KeysetCursor;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 1-to-1 conversations: get-or-create per pair, the inbox and requests folders, accepting a
 * request, read positions and unread counts (docs/architecture/messages.md).
 *
 * <p>Unread counter invariant: {@code unread_count} is the number of the peer's messages newer than
 * {@code last_read_message_id}. A send increments it under the participant row lock; a read locks
 * the row first and only then counts what is left, so a concurrent send is either counted by the
 * read or increments after it, never lost or doubled.
 */
@Service
public class ConversationService {

    private final JdbcClient jdbc;
    private final UserSummaryLoader users;
    private final MessageHydrator messages;
    private final RealtimePublisher realtime;
    private final IdGenerator ids;
    private final Clock clock;

    public ConversationService(JdbcClient jdbc, UserSummaryLoader users, MessageHydrator messages,
            RealtimePublisher realtime, IdGenerator ids, Clock clock) {
        this.jdbc = jdbc;
        this.users = users;
        this.messages = messages;
        this.realtime = realtime;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * The viewer's conversation with {@code username}, created if the pair has none yet. The
     * creator's side is accepted; the other side is accepted only if they follow the creator,
     * otherwise it waits in their requests.
     */
    @Transactional
    public Opened open(long viewerId, String username) {
        long peerId = userId(username);
        if (peerId == viewerId) {
            throw ApiProblem.cannotMessageSelf();
        }
        long low = Math.min(viewerId, peerId);
        long high = Math.max(viewerId, peerId);
        Long existing = pairConversation(low, high);
        if (existing != null) {
            return new Opened(get(viewerId, existing), false);
        }
        Instant now = clock.instant();
        Long created = jdbc.sql("""
                INSERT INTO conversations (id, user_low_id, user_high_id, created_at)
                VALUES (:id, :low, :high, :now)
                ON CONFLICT (user_low_id, user_high_id) DO NOTHING
                RETURNING id""")
                .param("id", ids.next())
                .param("low", low)
                .param("high", high)
                .param("now", Timestamp.from(now))
                .query(Long.class)
                .optional()
                .orElse(null);
        if (created == null) {
            // A concurrent request created it and committed; this statement sees it.
            return new Opened(get(viewerId, Objects.requireNonNull(pairConversation(low, high))), false);
        }
        insertParticipant(created, viewerId, peerId, true, now);
        insertParticipant(created, peerId, viewerId, follows(peerId, viewerId), now);
        return new Opened(get(viewerId, created), true);
    }

    @Transactional(readOnly = true)
    public ConversationView get(long viewerId, long conversationId) {
        List<ConversationRow> rows = jdbc.sql(SELECT_VIEW + " WHERE me.conversation_id = :conversation AND me.user_id = :viewer")
                .param("conversation", conversationId)
                .param("viewer", viewerId)
                .query((rs, i) -> conversationRow(rs))
                .list();
        if (rows.isEmpty()) {
            throw ApiProblem.conversationNotFound();
        }
        return hydrate(rows).getFirst();
    }

    /** One folder, most recent activity first; conversations without messages are not listed. */
    @Transactional(readOnly = true)
    public ConversationPage list(long viewerId, String folder, KeysetCursor cursor, int limit) {
        String after = cursor == null ? "" : " AND me.last_message_id < :after";
        JdbcClient.StatementSpec statement = jdbc.sql(SELECT_VIEW + """
                 WHERE me.user_id = :viewer AND me.folder = :folder AND me.last_message_id IS NOT NULL%s
                ORDER BY me.last_message_id DESC
                LIMIT :fetch""".formatted(after))
                .param("viewer", viewerId)
                .param("folder", folder)
                .param("fetch", limit + 1);
        if (cursor != null) {
            statement = statement.param("after", cursor.id());
        }
        List<ConversationRow> rows = statement.query((rs, i) -> conversationRow(rs)).list();
        boolean hasMore = rows.size() > limit;
        List<ConversationRow> page = hasMore ? rows.subList(0, limit) : rows;
        String next = hasMore ? KeysetCursor.ofTsid(page.getLast().lastMessageId()).encode() : null;
        return new ConversationPage(hydrate(page), next);
    }

    /** Moves a request to the inbox. Idempotent; a conversation already in the inbox stays there. */
    @Transactional
    public void accept(long viewerId, long conversationId) {
        Participant me = requireParticipant(viewerId, conversationId);
        if (accept(conversationId, viewerId, clock.instant())) {
            realtime.publish(new RealtimeEvents.ConversationAccepted(conversationId), viewerId, me.peerId());
        }
    }

    /**
     * Marks the conversation read up to {@code messageId}, which must belong to it. The read
     * position never moves backwards; the unread counter is recounted from the new position.
     */
    @Transactional
    public void markRead(long viewerId, long conversationId, long messageId) {
        Participant me = participant(viewerId, conversationId, " FOR UPDATE");
        boolean inConversation = jdbc.sql("SELECT 1 FROM messages WHERE id = :id AND conversation_id = :conversation")
                .param("id", messageId)
                .param("conversation", conversationId)
                .query(Integer.class)
                .optional()
                .isPresent();
        if (!inConversation) {
            throw ApiProblem.validation(List.of(new FieldError("messageId", "No such message in this conversation")));
        }
        if (me.lastReadMessageId() != null && me.lastReadMessageId() >= messageId) {
            return;
        }
        // A new statement after the lock: sees every send that committed before the lock was granted.
        jdbc.sql("""
                UPDATE conversation_participants
                SET last_read_message_id = :message,
                    unread_count = (SELECT count(*) FROM messages
                                    WHERE conversation_id = :conversation AND sender_id <> :viewer AND id > :message)
                WHERE conversation_id = :conversation AND user_id = :viewer""")
                .param("message", messageId)
                .param("conversation", conversationId)
                .param("viewer", viewerId)
                .update();
        RealtimeEvents.ConversationRead event = new RealtimeEvents.ConversationRead(conversationId, viewerId, messageId);
        if (ConversationView.INBOX.equals(me.folder())) {
            realtime.publish(event, viewerId, me.peerId());
        } else {
            // Reading a request is not revealed to its sender until it is accepted.
            realtime.publish(event, viewerId);
        }
    }

    /** Conversations with unread messages, per folder. */
    @Transactional(readOnly = true)
    public UnreadCounts unread(long viewerId) {
        Map<String, Integer> counts = jdbc.sql("""
                SELECT folder, count(*) AS n FROM conversation_participants
                WHERE user_id = :viewer AND unread_count > 0
                GROUP BY folder""")
                .param("viewer", viewerId)
                .query((rs, i) -> Map.entry(rs.getString("folder"), rs.getInt("n")))
                .list()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        return new UnreadCounts(counts.getOrDefault(ConversationView.INBOX, 0),
                counts.getOrDefault(ConversationView.REQUESTS, 0));
    }

    /** The viewer's side of the conversation; 404 for anyone who is not a participant. */
    public Participant requireParticipant(long viewerId, long conversationId) {
        return participant(viewerId, conversationId, "");
    }

    private Participant participant(long viewerId, long conversationId, String lock) {
        return jdbc.sql("""
                SELECT peer_id, folder, last_read_message_id FROM conversation_participants
                WHERE conversation_id = :conversation AND user_id = :viewer""" + lock)
                .param("conversation", conversationId)
                .param("viewer", viewerId)
                .query((rs, i) -> new Participant(rs.getLong("peer_id"), rs.getString("folder"),
                        (Long) rs.getObject("last_read_message_id")))
                .optional()
                .orElseThrow(ApiProblem::conversationNotFound);
    }

    /** Moves {@code userId}'s side to the inbox if it is still a request; true if it moved. */
    boolean accept(long conversationId, long userId, Instant now) {
        return jdbc.sql("""
                UPDATE conversation_participants SET folder = 'INBOX', accepted_at = :now
                WHERE conversation_id = :conversation AND user_id = :user AND folder = 'REQUESTS'""")
                .param("now", Timestamp.from(now))
                .param("conversation", conversationId)
                .param("user", userId)
                .update() == 1;
    }

    boolean follows(long followerId, long followeeId) {
        return jdbc.sql("SELECT 1 FROM follows WHERE follower_id = :follower AND followee_id = :followee")
                .param("follower", followerId)
                .param("followee", followeeId)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    private void insertParticipant(long conversationId, long userId, long peerId, boolean accepted, Instant now) {
        jdbc.sql("""
                INSERT INTO conversation_participants (conversation_id, user_id, peer_id, folder, accepted_at)
                VALUES (:conversation, :user, :peer, :folder, :accepted)""")
                .param("conversation", conversationId)
                .param("user", userId)
                .param("peer", peerId)
                .param("folder", accepted ? ConversationView.INBOX : ConversationView.REQUESTS)
                .param("accepted", accepted ? Timestamp.from(now) : null)
                .update();
    }

    private Long pairConversation(long low, long high) {
        return jdbc.sql("SELECT id FROM conversations WHERE user_low_id = :low AND user_high_id = :high")
                .param("low", low)
                .param("high", high)
                .query(Long.class)
                .optional()
                .orElse(null);
    }

    private long userId(String rawUsername) {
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

    /** The viewer's row joined with the peer's (read position, folder) and the conversation. */
    private static final String SELECT_VIEW = """
            SELECT me.conversation_id, me.peer_id, me.folder, me.unread_count, me.last_message_id,
                   peer.last_read_message_id AS peer_last_read, peer.folder AS peer_folder,
                   c.created_at, c.last_message_at
            FROM conversation_participants me
            JOIN conversation_participants peer
              ON peer.conversation_id = me.conversation_id AND peer.user_id = me.peer_id
            JOIN conversations c ON c.id = me.conversation_id""";

    private static ConversationRow conversationRow(ResultSet rs) throws SQLException {
        Timestamp lastMessageAt = rs.getTimestamp("last_message_at");
        return new ConversationRow(rs.getLong("conversation_id"), rs.getLong("peer_id"), rs.getString("folder"),
                rs.getInt("unread_count"), (Long) rs.getObject("last_message_id"),
                (Long) rs.getObject("peer_last_read"), rs.getString("peer_folder"),
                lastMessageAt != null ? lastMessageAt.toInstant() : rs.getTimestamp("created_at").toInstant());
    }

    /** Three queries for any number of conversations: peers, last messages, their shared posts. */
    private List<ConversationView> hydrate(List<ConversationRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, UserSummary> peers = users.load(rows.stream().map(ConversationRow::peerId).distinct().toList());
        List<Long> lastIds = rows.stream().map(ConversationRow::lastMessageId).filter(Objects::nonNull).toList();
        Map<Long, MessageView> lastMessages = lastIds.isEmpty() ? Map.of() : messages.hydrate(
                        jdbc.sql("SELECT " + MessageHydrator.COLUMNS + " FROM messages WHERE id IN (:ids)")
                                .param("ids", lastIds)
                                .query((rs, i) -> MessageHydrator.row(rs))
                                .list())
                .stream()
                .collect(Collectors.toMap(view -> Long.parseLong(view.id()), Function.identity()));
        return rows.stream()
                .map(row -> new ConversationView(Long.toString(row.id()), peers.get(row.peerId()), row.folder(),
                        row.lastMessageId() == null ? null : lastMessages.get(row.lastMessageId()), row.unreadCount(),
                        ConversationView.INBOX.equals(row.peerFolder()) && row.peerLastRead() != null
                                ? Long.toString(row.peerLastRead())
                                : null,
                        row.updatedAt()))
                .toList();
    }

    private record ConversationRow(long id, long peerId, String folder, int unreadCount, Long lastMessageId,
            Long peerLastRead, String peerFolder, Instant updatedAt) {
    }

    public record Participant(long peerId, String folder, Long lastReadMessageId) {
    }

    public record Opened(ConversationView conversation, boolean created) {
    }

    public record ConversationPage(List<ConversationView> items, String nextCursor) {
    }

    public record UnreadCounts(int inbox, int requests) {
    }
}
