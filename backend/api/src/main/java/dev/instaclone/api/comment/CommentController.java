package dev.instaclone.api.comment;

import dev.instaclone.api.auth.CurrentUser;
import dev.instaclone.api.post.PostController;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.api.web.ProblemSchema;
import dev.instaclone.common.page.KeysetCursor;
import dev.instaclone.common.page.PageSize;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
public class CommentController {

    private final CommentService comments;

    public CommentController(CommentService comments) {
        this.comments = comments;
    }

    @PostMapping(path = "/posts/{postId}/comments", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Comment on a post")
    @ApiResponse(responseCode = "201", description = "The new comment")
    @ApiResponse(responseCode = "400", description = "Blank, or longer than 500 characters after trimming", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No such post", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public CommentView add(@AuthenticationPrincipal Jwt jwt, @PathVariable String postId,
            @RequestBody AddCommentRequest body) {
        return comments.add(CurrentUser.id(jwt), PostController.parsePostId(postId), body.text());
    }

    @GetMapping("/posts/{postId}/comments")
    @Operation(summary = "A post's comments, newest first")
    @ApiResponse(responseCode = "200", description = "One page")
    @ApiResponse(responseCode = "400", description = "Invalid cursor or limit", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No such post", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public CommentPageResponse list(@AuthenticationPrincipal Jwt jwt, @PathVariable String postId,
            @Parameter(description = "nextCursor of the previous page") @RequestParam(required = false) String cursor,
            @Parameter(description = "1 to 50, default 20") @RequestParam(required = false) Integer limit) {
        CommentService.CommentPage page = comments.list(CurrentUser.id(jwt), PostController.parsePostId(postId),
                KeysetCursor.decodeTsidOrNull(cursor), PageSize.resolve(limit));
        return new CommentPageResponse(page.items(), page.nextCursor());
    }

    @DeleteMapping("/comments/{commentId}")
    @Operation(summary = "Delete a comment you wrote, or one on your post")
    @ApiResponse(responseCode = "204", description = "Deleted")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "403", description = "Neither your comment nor your post", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No such comment", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable String commentId) {
        long id;
        try {
            id = Long.parseLong(commentId);
        } catch (NumberFormatException e) {
            throw ApiProblem.commentNotFound();
        }
        comments.delete(CurrentUser.id(jwt), id);
        return ResponseEntity.noContent().build();
    }

    @Schema(name = "AddCommentRequest", requiredProperties = "text")
    public record AddCommentRequest(@Schema(description = "1 to 500 characters after trimming") String text) {
    }

    @Schema(name = "CommentPage", requiredProperties = {"items", "nextCursor"})
    public record CommentPageResponse(List<CommentView> items,
            @Schema(nullable = true, description = "null on the last page") String nextCursor) {
    }
}
