package dev.instaclone.api.message;

import dev.instaclone.api.ratelimit.RateLimiter;
import dev.instaclone.api.realtime.RealtimeEvents;
import dev.instaclone.api.realtime.RealtimePublisher;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.common.account.FieldError;
import dev.instaclone.common.id.IdGenerator;
import dev.instaclone.common.page.KeysetCursor;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sending and reading messages. A send is idempotent per sender and {@code clientMessageId}: the
 * unique constraint decides between concurrent duplicates, and a replay returns the stored message
 * without counting against the rate limit or announcing it again.
 */
@Service
public class MessageService {

    public static final int MAX_LENGTH = 1000;
    public static final int DEFAULT_PAGE = 30;
    public static final int MAX_PAGE = 100;
    static final String RATE_LIMIT_RULE = "message-user";

    private final JdbcClient jdbc;
    private final ConversationService conversations;
    private final MessageHydrator hydrator;
    private final RealtimePublisher realtime;
    private final RateLimiter rateLimiter;
    private final IdGenerator ids;
    private final Clock clock;

    public MessageService(JdbcClient jdbc, ConversationService conversations, MessageHydrator hydrator,
            RealtimePublisher realtime, RateLimiter rateLimiter, IdGenerator ids, Clock clock) {
        this.jdbc = jdbc;
        this.conversations = conversations;
        this.hydrator = hydrator;
        this.realtime = realtime;
        this.rateLimiter = rateLimiter;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * Sends text or a post share. Sending accepts the conversation for the sender (a reply accepts
     * a request); the recipient's side moves to the inbox automatically if they follow the sender.
     */
    @Transactional
    public Sent send(long senderId, long conversationId, String rawClientMessageId, String rawText, String rawPostId) {
        UUID clientMessageId = clientMessageId(rawClientMessageId);
        Content content = content(rawText, rawPostId);
        ConversationService.Participant sender = conversations.requireParticipant(senderId, conversationId);
        MessageHydrator.MessageRow existing = bySender(senderId, clientMessageId);
        if (existing != null) {
            return replay(existing, conversationId);
        }
        RateLimiter.Decision decision = rateLimiter.consume(RATE_LIMIT_RULE, Long.toString(senderId));
        if (!decision.allowed()) {
            throw ApiProblem.rateLimited(decision.retryAfter());
        }
        if (content.postId() != null) {
            requirePublishedPost(content.postId());
        }
        long id = ids.next();
        Instant now = clock.instant();
        MessageHydrator.MessageRow row = jdbc.sql("""
                INSERT INTO messages (id, conversation_id, sender_id, client_message_id, kind, text, post_id, created_at)
                VALUES (:id, :conversation, :sender, :clientId, :kind, :text, :post, :now)
                ON CONFLICT (sender_id, client_message_id) DO NOTHING
                RETURNING %s""".formatted(MessageHydrator.COLUMNS))
                .param("id", id)
                .param("conversation", conversationId)
                .param("sender", senderId)
                .param("clientId", clientMessageId)
                .param("kind", content.postId() == null ? MessageView.TEXT : MessageView.POST_SHARE)
                .param("text", content.text())
                .param("post", content.postId())
                .param("now", Timestamp.from(now))
                .query((rs, i) -> MessageHydrator.row(rs))
                .optional()
                .orElse(null);
        if (row == null) {
            // A concurrent duplicate committed first.
            return replay(bySender(senderId, clientMessageId), conversationId);
        }
        long recipientId = sender.peerId();
        // The conversation row first: concurrent sends in one conversation queue here, so the
        // participant rows below are always locked in the same order.
        jdbc.sql("""
                UPDATE conversations
                SET last_message_id = GREATEST(last_message_id, :message), last_message_at = GREATEST(last_message_at, :now)
                WHERE id = :conversation""")
                .param("message", id)
                .param("now", Timestamp.from(now))
                .param("conversation", conversationId)
                .update();
        jdbc.sql("""
                UPDATE conversation_participants
                SET last_message_id = GREATEST(last_message_id, :message),
                    unread_count = unread_count + CASE
                        WHEN user_id = :recipient AND :message > COALESCE(last_read_message_id, 0) THEN 1 ELSE 0 END
                WHERE conversation_id = :conversation""")
                .param("message", id)
                .param("recipient", recipientId)
                .param("conversation", conversationId)
                .update();
        boolean accepted = conversations.accept(conversationId, senderId, now);
        if (conversations.follows(recipientId, senderId)) {
            accepted |= conversations.accept(conversationId, recipientId, now);
        }
        MessageView view = hydrator.hydrate(row);
        realtime.publish(new RealtimeEvents.MessageCreated(view), senderId, recipientId);
        if (accepted) {
            realtime.publish(new RealtimeEvents.ConversationAccepted(conversationId), senderId, recipientId);
        }
        return new Sent(view, true);
    }

    /** Newest first. */
    @Transactional(readOnly = true)
    public MessagePage list(long viewerId, long conversationId, KeysetCursor before, int limit) {
        conversations.requireParticipant(viewerId, conversationId);
        String older = before == null ? "" : " AND id < :before";
        JdbcClient.StatementSpec statement = jdbc.sql("""
                SELECT %s FROM messages
                WHERE conversation_id = :conversation%s
                ORDER BY id DESC
                LIMIT :fetch""".formatted(MessageHydrator.COLUMNS, older))
                .param("conversation", conversationId)
                .param("fetch", limit + 1);
        if (before != null) {
            statement = statement.param("before", before.id());
        }
        List<MessageHydrator.MessageRow> rows = statement.query((rs, i) -> MessageHydrator.row(rs)).list();
        boolean hasMore = rows.size() > limit;
        List<MessageHydrator.MessageRow> page = hasMore ? rows.subList(0, limit) : rows;
        String next = hasMore ? KeysetCursor.ofTsid(page.getLast().id()).encode() : null;
        return new MessagePage(hydrator.hydrate(page), next);
    }

    private Sent replay(MessageHydrator.MessageRow existing, long conversationId) {
        if (existing.conversationId() != conversationId) {
            throw ApiProblem.clientMessageIdReused();
        }
        return new Sent(hydrator.hydrate(existing), false);
    }

    private MessageHydrator.MessageRow bySender(long senderId, UUID clientMessageId) {
        return jdbc.sql("SELECT " + MessageHydrator.COLUMNS
                        + " FROM messages WHERE sender_id = :sender AND client_message_id = :clientId")
                .param("sender", senderId)
                .param("clientId", clientMessageId)
                .query((rs, i) -> MessageHydrator.row(rs))
                .optional()
                .orElse(null);
    }

    /** Only published posts can be shared (the post's own visibility rule for everyone else). */
    private void requirePublishedPost(long postId) {
        jdbc.sql("SELECT 1 FROM posts WHERE id = :id AND status = 'PUBLISHED'")
                .param("id", postId)
                .query(Integer.class)
                .optional()
                .orElseThrow(ApiProblem::postNotFound);
    }

    private static UUID clientMessageId(String raw) {
        if (raw == null || raw.isBlank()) {
            throw ApiProblem.validation(List.of(new FieldError("clientMessageId", "Required")));
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            throw ApiProblem.validation(List.of(new FieldError("clientMessageId", "Must be a UUID")));
        }
    }

    /** Exactly one of text (1 to 1000 characters after trimming) and post id. */
    static Content content(String rawText, String rawPostId) {
        if (rawText != null && rawPostId != null) {
            throw ApiProblem.validation(List.of(new FieldError("postId", "Send either text or a post, not both")));
        }
        if (rawPostId != null) {
            try {
                return new Content(null, Long.parseLong(rawPostId));
            } catch (NumberFormatException e) {
                throw ApiProblem.postNotFound();
            }
        }
        String text = rawText == null ? "" : rawText.strip();
        if (text.isEmpty()) {
            throw ApiProblem.validation(List.of(new FieldError("text", "Write something first")));
        }
        if (text.codePointCount(0, text.length()) > MAX_LENGTH) {
            throw ApiProblem.validation(List.of(
                    new FieldError("text", "Messages can be at most %d characters".formatted(MAX_LENGTH))));
        }
        return new Content(text, null);
    }

    record Content(String text, Long postId) {
    }

    public record Sent(MessageView message, boolean created) {
    }

    public record MessagePage(List<MessageView> items, String nextCursor) {
    }
}
