package dev.instaclone.api.like;

import dev.instaclone.api.auth.CurrentUser;
import dev.instaclone.api.post.PostController;
import dev.instaclone.api.web.ProblemSchema;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** PUT likes, DELETE unlikes: both idempotent, so clients can retry and send the state they want. */
@RestController
@RequestMapping(path = "/api/v1/posts/{postId}/like", produces = MediaType.APPLICATION_JSON_VALUE)
public class LikeController {

    private final LikeService likes;

    public LikeController(LikeService likes) {
        this.likes = likes;
    }

    @PutMapping
    @Operation(summary = "Like a post (no change if you already like it)")
    @ApiResponse(responseCode = "200", description = "You like the post")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No such post", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public LikeResponse like(@AuthenticationPrincipal Jwt jwt, @PathVariable String postId) {
        return LikeResponse.of(likes.like(CurrentUser.id(jwt), PostController.parsePostId(postId)));
    }

    @DeleteMapping
    @Operation(summary = "Remove your like (no change if you do not like the post)")
    @ApiResponse(responseCode = "200", description = "You do not like the post")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No such post", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public LikeResponse unlike(@AuthenticationPrincipal Jwt jwt, @PathVariable String postId) {
        return LikeResponse.of(likes.unlike(CurrentUser.id(jwt), PostController.parsePostId(postId)));
    }

    @Schema(name = "LikeResponse", requiredProperties = {"liked", "likeCount"})
    public record LikeResponse(boolean liked, long likeCount) {
        static LikeResponse of(LikeService.LikeState state) {
            return new LikeResponse(state.liked(), state.likeCount());
        }
    }
}
