package dev.instaclone.api.post;

import dev.instaclone.api.profile.UserSummary;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/**
 * The one post representation: single post page now, the feed later. Later changes add fields
 * (like count, liked-by-me, comment count); clients must ignore fields they do not know.
 * Ids are strings: 64-bit TSIDs exceed JavaScript's safe integer range.
 */
@Schema(name = "Post", requiredProperties = {"id", "author", "caption", "media", "createdAt", "likeCount", "likedByMe",
        "commentCount"})
public record PostView(
        String id,
        UserSummary author,
        String caption,
        List<MediaRef> media,
        Instant createdAt,
        long likeCount,
        @Schema(description = "Whether the requesting user likes this post") boolean likedByMe,
        long commentCount) {

    @Schema(name = "PostMedia", requiredProperties = {"id", "url"})
    public record MediaRef(String id, String url) {
    }
}
