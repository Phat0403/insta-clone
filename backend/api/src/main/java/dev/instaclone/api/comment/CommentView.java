package dev.instaclone.api.comment;

import dev.instaclone.api.profile.UserSummary;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

@Schema(name = "Comment", requiredProperties = {"id", "postId", "author", "text", "createdAt"})
public record CommentView(
        String id,
        String postId,
        UserSummary author,
        @Schema(description = "Plain text, trimmed; clients must not interpret it as markup") String text,
        Instant createdAt) {
}
