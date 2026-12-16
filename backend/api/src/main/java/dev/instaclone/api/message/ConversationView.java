package dev.instaclone.api.message;

import dev.instaclone.api.profile.UserSummary;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** A 1-to-1 conversation as the requesting participant sees it. */
@Schema(name = "Conversation", requiredProperties = {"id", "peer", "folder", "lastMessage", "unreadCount",
        "peerLastReadMessageId", "updatedAt"})
public record ConversationView(
        String id,
        @Schema(description = "The other participant") UserSummary peer,
        @Schema(allowableValues = {"INBOX", "REQUESTS"}, description = "Where the conversation is filed for you")
        String folder,
        @Schema(nullable = true, description = "null until the first message") MessageView lastMessage,
        @Schema(description = "Messages from the peer you have not read") int unreadCount,
        @Schema(nullable = true, description = "The newest message the peer has read; null until they read one, "
                + "and while the conversation is still in the peer's requests") String peerLastReadMessageId,
        @Schema(description = "Time of the last message, or of creation while empty") Instant updatedAt) {

    public static final String INBOX = "INBOX";
    public static final String REQUESTS = "REQUESTS";
}
