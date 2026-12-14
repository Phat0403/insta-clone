package dev.instaclone.api.post;

import dev.instaclone.api.auth.CurrentUser;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.api.web.ProblemSchema;
import dev.instaclone.common.account.FieldError;
import dev.instaclone.common.page.KeysetCursor;
import dev.instaclone.common.page.PageSize;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.ArrayList;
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
public class PostController {

    private final PostService posts;

    public PostController(PostService posts) {
        this.posts = posts;
    }

    @PostMapping(path = "/posts", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Publish a post from 1 to 10 of your uploaded images, in display order")
    @ApiResponse(responseCode = "201", description = "The new post, PROCESSING: others see it once its images are processed")
    @ApiResponse(responseCode = "400", description = "Wrong number of images, repeated image or caption too long", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "An image is not yours or does not exist", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "409", description = "An image is not uploaded yet or already in use", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public PostView create(@AuthenticationPrincipal Jwt jwt, @RequestBody CreatePostRequest body) {
        return posts.create(CurrentUser.id(jwt), parseIds(body.mediaIds()), body.caption());
    }

    @GetMapping("/posts/{postId}")
    @Operation(summary = "One post")
    @ApiResponse(responseCode = "200", description = "The post")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No such post, or someone else's post that is not published", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public PostView get(@AuthenticationPrincipal Jwt jwt, @PathVariable String postId) {
        return posts.get(CurrentUser.id(jwt), parsePostId(postId));
    }

    @DeleteMapping("/posts/{postId}")
    @Operation(summary = "Delete your post")
    @ApiResponse(responseCode = "204", description = "Deleted")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "403", description = "Not your post", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No such post", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable String postId) {
        posts.delete(CurrentUser.id(jwt), parsePostId(postId));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/users/{username}/posts")
    @Operation(summary = "A user's posts for the profile grid, newest first; your own include PROCESSING and FAILED posts")
    @ApiResponse(responseCode = "200", description = "One page")
    @ApiResponse(responseCode = "400", description = "Invalid cursor or limit", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No user has this username", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public GridResponse grid(@AuthenticationPrincipal Jwt jwt, @PathVariable String username,
            @Parameter(description = "nextCursor of the previous page") @RequestParam(required = false) String cursor,
            @Parameter(description = "1 to 50, default 20") @RequestParam(required = false) Integer limit) {
        PostService.GridPage page = posts.grid(CurrentUser.id(jwt), username, KeysetCursor.decodeTsidOrNull(cursor),
                PageSize.resolve(limit));
        return new GridResponse(page.items().stream()
                .map(item -> new GridItemResponse(item.id(), item.thumbnailUrl(), item.mediaCount(), item.status(),
                        item.blurhash()))
                .toList(), page.nextCursor());
    }

    /** A post id from the path; anything that is not a number cannot be a post, so 404. */
    public static long parsePostId(String id) {
        try {
            return Long.parseLong(id);
        } catch (NumberFormatException e) {
            throw ApiProblem.postNotFound();
        }
    }

    /** Unparseable ids become null entries, which {@link PostRules} reports as a field error. */
    private static List<Long> parseIds(List<String> raw) {
        if (raw == null) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>(raw.size());
        for (String id : raw) {
            try {
                ids.add(id == null ? null : Long.parseLong(id));
            } catch (NumberFormatException e) {
                throw ApiProblem.validation(List.of(new FieldError("mediaIds", "Unknown media id: " + id)));
            }
        }
        return ids;
    }

    @Schema(name = "CreatePostRequest", requiredProperties = "mediaIds")
    public record CreatePostRequest(
            @Schema(description = "1 to 10 distinct media ids of your UPLOADED images, in display order") List<String> mediaIds,
            @Schema(description = "At most 2,200 characters, stored exactly as sent", nullable = true) String caption) {
    }

    @Schema(name = "PostGridItem", requiredProperties = {"id", "thumbnailUrl", "mediaCount", "status", "blurhash"})
    public record GridItemResponse(
            String id,
            @Schema(nullable = true, description = "A square-tile sized image; null while the post is processed")
            String thumbnailUrl,
            int mediaCount,
            @Schema(allowableValues = {"PROCESSING", "PUBLISHED", "FAILED"}) String status,
            @Schema(nullable = true, description = "BlurHash placeholder of the first image, once processed")
            String blurhash) {
    }

    @Schema(name = "PostGridPage", requiredProperties = {"items", "nextCursor"})
    public record GridResponse(List<GridItemResponse> items,
            @Schema(nullable = true, description = "null on the last page") String nextCursor) {
    }
}
