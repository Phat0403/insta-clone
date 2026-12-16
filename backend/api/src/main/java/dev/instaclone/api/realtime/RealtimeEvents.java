package dev.instaclone.api.realtime;

import dev.instaclone.api.message.MessageView;

/**
 * Server-to-client frames on the realtime socket. Each serializes to a JSON object whose
 * {@code type} tells the client what happened; the socket is a hint and REST stays the source
 * of truth (docs/architecture/messages.md).
 */
public final class RealtimeEvents {

    private RealtimeEvents() {
    }

    public record MessageCreated(String type, String conversationId, MessageView message) {

        public MessageCreated(MessageView message) {
            this("message.created", message.conversationId(), message);
        }
    }

    public record ConversationRead(String type, String conversationId, String readerId, String messageId) {

        public ConversationRead(long conversationId, long readerId, long messageId) {
            this("conversation.read", Long.toString(conversationId), Long.toString(readerId),
                    Long.toString(messageId));
        }
    }

    public record ConversationAccepted(String type, String conversationId) {

        public ConversationAccepted(long conversationId) {
            this("conversation.accepted", Long.toString(conversationId));
        }
    }

    public record Typing(String type, String conversationId, String userId) {

        public Typing(long conversationId, long userId) {
            this("typing", Long.toString(conversationId), Long.toString(userId));
        }
    }
}
