package dev.instaclone.api.profile;

import io.swagger.v3.oas.annotations.media.Schema;

/** Who wrote something: shown next to posts and comments. */
@Schema(name = "UserSummary", requiredProperties = {"id", "username", "displayName", "avatarUrl"})
public record UserSummary(
        String id,
        String username,
        @Schema(nullable = true) String displayName,
        @Schema(nullable = true) String avatarUrl) {
}
