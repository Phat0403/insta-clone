package dev.instaclone.api.realtime;

import dev.instaclone.api.message.ConversationService;
import dev.instaclone.api.web.ApiProblem;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The realtime socket at {@code /api/v1/realtime}. The handshake already redeemed a ticket (see
 * {@link TicketHandshakeInterceptor}); here a connection joins {@link RealtimeSessions}. Clients
 * send {@code pong} (answering the server's ping) and {@code typing}, which is relayed to the
 * conversation's other participant if the sender is a participant. Anything else is ignored.
 */
@Component
public class RealtimeSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(RealtimeSocketHandler.class);

    static final String USER_ATTRIBUTE = "realtime.userId";
    private static final String CONNECTION_ATTRIBUTE = "realtime.connection";
    /** Clients send typing at most every 3 s; more than one a second from one socket is dropped unread. */
    private static final long TYPING_INTERVAL_NANOS = Duration.ofSeconds(1).toNanos();

    private final RealtimeSessions sessions;
    private final RealtimePublisher publisher;
    private final ConversationService conversations;
    private final RealtimeProperties properties;
    private final JsonMapper json;

    public RealtimeSocketHandler(RealtimeSessions sessions, RealtimePublisher publisher,
            ConversationService conversations, RealtimeProperties properties, JsonMapper json) {
        this.sessions = sessions;
        this.publisher = publisher;
        this.conversations = conversations;
        this.properties = properties;
        this.json = json;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        long userId = (Long) session.getAttributes().get(USER_ATTRIBUTE);
        RealtimeConnection connection = new RealtimeConnection(userId, session, properties.sendBufferFrames());
        session.getAttributes().put(CONNECTION_ATTRIBUTE, connection);
        connection.start();
        try {
            sessions.register(connection);
        } catch (RuntimeException e) {
            // Without a subscription this socket would stay silent; the client reconnects with backoff.
            log.warn("Could not subscribe realtime socket of user {}: {}", userId, e.toString());
            connection.close(CloseStatus.SERVER_ERROR);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        RealtimeConnection connection = connection(session);
        if (connection == null) {
            return;
        }
        connection.touch();
        JsonNode frame;
        try {
            frame = json.readTree(message.getPayload());
        } catch (JacksonException e) {
            return;
        }
        if ("typing".equals(frame.path("type").asString(""))) {
            typing(connection, frame.path("conversationId").asString(""));
        }
    }

    private void typing(RealtimeConnection connection, String rawConversationId) {
        long conversationId;
        try {
            conversationId = Long.parseLong(rawConversationId);
        } catch (NumberFormatException e) {
            return;
        }
        if (!connection.typingAllowed(System.nanoTime(), TYPING_INTERVAL_NANOS)) {
            return;
        }
        long peerId;
        try {
            peerId = conversations.requireParticipant(connection.userId(), conversationId).peerId();
        } catch (ApiProblem notAParticipant) {
            return;
        }
        publisher.publish(new RealtimeEvents.Typing(conversationId, connection.userId()), peerId);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        RealtimeConnection connection = connection(session);
        if (connection != null) {
            connection.close(CloseStatus.SERVER_ERROR);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        RealtimeConnection connection = connection(session);
        if (connection != null) {
            connection.close(status);
            sessions.unregister(connection);
        }
    }

    private static RealtimeConnection connection(WebSocketSession session) {
        return (RealtimeConnection) session.getAttributes().get(CONNECTION_ATTRIBUTE);
    }
}
