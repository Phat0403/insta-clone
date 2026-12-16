package dev.instaclone.api.message;

import dev.instaclone.api.profile.UserSummary;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** One direct message, as the REST API and the realtime {@code message.created} event carry it. */
@Schema(name = "Message", requiredProperties = {"id", "conversationId", "senderId", "clientMessageId", "kind", "text",
        "post", "createdAt"})
public record MessageView(
        String id,
        String conversationId,
        String senderId,
        @Schema(format = "uuid", description = "The sender's idempotency key") String clientMessageId,
        @Schema(allowableValues = {"TEXT", "POST_SHARE"}) String kind,
        @Schema(nullable = true, description = "TEXT only: plain text, trimmed, line breaks kept; never markup")
        String text,
        @Schema(nullable = true, description = "POST_SHARE only; null when the post was deleted or is not published")
        SharedPost post,
        Instant createdAt) {

    public static final String TEXT = "TEXT";
    public static final String POST_SHARE = "POST_SHARE";

    @Schema(name = "SharedPost", requiredProperties = {"id", "author", "thumbnailUrl", "caption"})
    public record SharedPost(
            String id,
            UserSummary author,
            @Schema(nullable = true, description = "The first image, tile sized") String thumbnailUrl,
            @Schema(nullable = true, description = "null when the post has no caption") String caption) {
    }
}
