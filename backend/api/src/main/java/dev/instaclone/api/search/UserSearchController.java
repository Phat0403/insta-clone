package dev.instaclone.api.search;

import dev.instaclone.api.web.ProblemSchema;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class UserSearchController {

    private final UserSearchService search;

    public UserSearchController(UserSearchService search) {
        this.search = search;
    }

    @GetMapping(path = "/api/v1/search/users", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Users whose username starts with q: exact match first, then most followed")
    @ApiResponse(responseCode = "200", description = "Up to limit users; not paginated")
    @ApiResponse(responseCode = "400", description = "q shorter than 2 characters, or limit outside 1 to 20", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public UserSearchResponse search(
            @Parameter(description = "Username prefix; surrounding spaces, one leading @ and case are ignored") @RequestParam(required = false) String q,
            @Parameter(description = "1 to 20, default 10") @RequestParam(required = false) Integer limit) {
        return new UserSearchResponse(search.search(q, limit));
    }

    @Schema(name = "UserSearchResponse", requiredProperties = "items")
    public record UserSearchResponse(List<UserSearchResult> items) {
    }
}
