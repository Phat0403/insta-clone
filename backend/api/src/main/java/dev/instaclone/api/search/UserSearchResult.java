package dev.instaclone.api.search;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "UserSearchResult", requiredProperties = {"id", "username", "displayName", "avatarUrl", "followerCount"})
public record UserSearchResult(
        String id,
        String username,
        @Schema(nullable = true) String displayName,
        @Schema(nullable = true) String avatarUrl,
        long followerCount) {
}
