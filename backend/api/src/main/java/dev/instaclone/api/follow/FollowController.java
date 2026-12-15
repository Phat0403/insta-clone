package dev.instaclone.api.follow;

import dev.instaclone.api.auth.CurrentUser;
import dev.instaclone.api.web.ProblemSchema;
import dev.instaclone.common.page.KeysetCursor;
import dev.instaclone.common.page.PageSize;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/users/{username}", produces = MediaType.APPLICATION_JSON_VALUE)
public class FollowController {

    private final FollowService follows;

    public FollowController(FollowService follows) {
        this.follows = follows;
    }

    @PutMapping("/follow")
    @Operation(summary = "Follow a user (idempotent)")
    @ApiResponse(responseCode = "200", description = "The viewer follows the user")
    @ApiResponse(responseCode = "400", description = "Following yourself", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No user has this username", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public FollowResponse follow(@AuthenticationPrincipal Jwt jwt, @PathVariable String username) {
        return FollowResponse.of(follows.follow(CurrentUser.id(jwt), username));
    }

    @DeleteMapping("/follow")
    @Operation(summary = "Unfollow a user (idempotent)")
    @ApiResponse(responseCode = "200", description = "The viewer does not follow the user")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No user has this username", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public FollowResponse unfollow(@AuthenticationPrincipal Jwt jwt, @PathVariable String username) {
        return FollowResponse.of(follows.unfollow(CurrentUser.id(jwt), username));
    }

    @GetMapping("/followers")
    @Operation(summary = "Users following this user, most recent first")
    @ApiResponse(responseCode = "200", description = "One page")
    @ApiResponse(responseCode = "400", description = "Invalid cursor or limit", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No user has this username", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public UserPage followers(@AuthenticationPrincipal Jwt jwt, @PathVariable String username,
            @Parameter(description = "nextCursor of the previous page") @RequestParam(required = false) String cursor,
            @Parameter(description = "1 to 50, default 20") @RequestParam(required = false) Integer limit) {
        return UserPage.of(follows.followers(CurrentUser.id(jwt), username, KeysetCursor.decodeOrNull(cursor),
                PageSize.resolve(limit)));
    }

    @GetMapping("/following")
    @Operation(summary = "Users this user follows, most recent first")
    @ApiResponse(responseCode = "200", description = "One page")
    @ApiResponse(responseCode = "400", description = "Invalid cursor or limit", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No user has this username", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public UserPage following(@AuthenticationPrincipal Jwt jwt, @PathVariable String username,
            @Parameter(description = "nextCursor of the previous page") @RequestParam(required = false) String cursor,
            @Parameter(description = "1 to 50, default 20") @RequestParam(required = false) Integer limit) {
        return UserPage.of(follows.following(CurrentUser.id(jwt), username, KeysetCursor.decodeOrNull(cursor),
                PageSize.resolve(limit)));
    }

    @Schema(name = "FollowResponse", requiredProperties = {"following", "followerCount"})
    public record FollowResponse(boolean following, int followerCount) {

        static FollowResponse of(FollowService.FollowState state) {
            return new FollowResponse(state.following(), state.followerCount());
        }
    }

    @Schema(name = "UserListItem", requiredProperties = {"id", "username", "displayName", "avatarUrl", "followedByMe"})
    public record UserListItem(String id, String username, @Schema(nullable = true) String displayName,
            @Schema(nullable = true, description = "Public URL of the avatar; null when the user has none") String avatarUrl,
            boolean followedByMe) {
    }

    @Schema(name = "UserPage", requiredProperties = {"items", "nextCursor"})
    public record UserPage(List<UserListItem> items, @Schema(nullable = true, description = "null on the last page") String nextCursor) {

        static UserPage of(FollowService.Page page) {
            return new UserPage(page.items().stream()
                    .map(e -> new UserListItem(Long.toString(e.id()), e.username(), e.displayName(), e.avatarUrl(),
                            e.followedByMe()))
                    .toList(), page.nextCursor());
        }
    }
}
