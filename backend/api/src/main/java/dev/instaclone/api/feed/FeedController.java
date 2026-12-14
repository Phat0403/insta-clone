package dev.instaclone.api.feed;

import dev.instaclone.api.auth.CurrentUser;
import dev.instaclone.api.post.PostView;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class FeedController {

    private final FeedService feed;

    public FeedController(FeedService feed) {
        this.feed = feed;
    }

    @GetMapping(path = "/api/v1/feed", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Your home feed: posts by people you follow and by you, newest first")
    @ApiResponse(responseCode = "200", description = "One page")
    @ApiResponse(responseCode = "400", description = "Invalid cursor or limit; restart from the first page", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public FeedResponse read(@AuthenticationPrincipal Jwt jwt,
            @Parameter(description = "nextCursor of the previous page") @RequestParam(required = false) String cursor,
            @Parameter(description = "1 to 50, default 20") @RequestParam(required = false) Integer limit) {
        FeedService.FeedPage page = feed.read(CurrentUser.id(jwt), KeysetCursor.decodeTsidOrNull(cursor),
                PageSize.resolve(limit));
        return new FeedResponse(page.items(), page.nextCursor());
    }

    @Schema(name = "FeedPage", requiredProperties = {"items", "nextCursor"})
    public record FeedResponse(List<PostView> items,
            @Schema(nullable = true, description = "null on the last page") String nextCursor) {
    }
}
