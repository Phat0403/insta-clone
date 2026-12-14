package dev.instaclone.api.post;

import dev.instaclone.api.media.MediaImages;
import dev.instaclone.api.profile.UserSummary;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/**
 * The one post representation: single post page, profile and feed. Later changes add fields;
 * clients must ignore fields they do not know. Ids are strings: 64-bit TSIDs exceed JavaScript's
 * safe integer range.
 */
@Schema(name = "Post", requiredProperties = {"id", "author", "caption", "media", "createdAt", "likeCount", "likedByMe",
        "commentCount", "status", "failureReason"})
public record PostView(
        String id,
        UserSummary author,
        String caption,
        List<MediaRef> media,
        Instant createdAt,
        long likeCount,
        @Schema(description = "Whether the requesting user likes this post") boolean likedByMe,
        long commentCount,
        @Schema(description = "Only the author ever sees PROCESSING or FAILED posts",
                allowableValues = {"PROCESSING", "PUBLISHED", "FAILED"}) String status,
        @Schema(nullable = true, description = "Why processing failed, for the author; null unless FAILED") String failureReason) {

    @Schema(name = "PostMedia", requiredProperties = {"id", "url", "width", "height", "blurhash", "variants"})
    public record MediaRef(
            String id,
            @Schema(nullable = true, description = "The largest image; null while the upload is being processed") String url,
            @Schema(nullable = true, description = "Upright width in pixels, once processed") Integer width,
            @Schema(nullable = true, description = "Upright height in pixels, once processed") Integer height,
            @Schema(nullable = true, description = "BlurHash placeholder, once processed") String blurhash,
            @Schema(description = "Every processed size, narrowest first (for srcset); empty until processed")
            List<MediaImages.Variant> variants) {

        static MediaRef of(long id, MediaImages.Image image) {
            return new MediaRef(Long.toString(id), image.url(), image.width(), image.height(), image.blurhash(),
                    image.variants());
        }
    }
}
