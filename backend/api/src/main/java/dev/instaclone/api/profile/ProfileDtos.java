package dev.instaclone.api.profile;

import dev.instaclone.api.auth.User;
import io.swagger.v3.oas.annotations.media.Schema;

public final class ProfileDtos {

    private ProfileDtos() {
    }

    /** Public profile. Later changes add fields (avatar, follow state); clients must ignore unknown fields. */
    @Schema(name = "Profile", requiredProperties = {"id", "username", "displayName", "bio", "postCount",
            "followerCount", "followingCount", "followedByMe", "avatarUrl"})
    public record ProfileResponse(
            String id,
            String username,
            @Schema(nullable = true) String displayName,
            @Schema(nullable = true) String bio,
            int postCount,
            int followerCount,
            int followingCount,
            @Schema(description = "Whether the signed-in viewer follows this user; false on the own profile") boolean followedByMe,
            @Schema(nullable = true, description = "Public URL of the avatar image, null when none is set") String avatarUrl) {

        static ProfileResponse of(User user, boolean followedByMe, String avatarUrl) {
            return new ProfileResponse(Long.toString(user.getId()), user.getUsername(), user.getDisplayName(),
                    user.getBio(), user.getPostCount(), user.getFollowerCount(), user.getFollowingCount(),
                    followedByMe, avatarUrl);
        }
    }

    /** Documentation of the PATCH body: an omitted field is unchanged, an empty string clears it. */
    @Schema(name = "UpdateProfileRequest")
    public record UpdateProfileRequest(
            @Schema(description = "At most 50 characters, no line breaks; empty clears", nullable = true) String displayName,
            @Schema(description = "At most 150 characters, line breaks allowed; empty clears", nullable = true) String bio) {
    }
}
