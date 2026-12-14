package dev.instaclone.api.profile;

import dev.instaclone.api.auth.CurrentUser;
import dev.instaclone.api.auth.User;
import dev.instaclone.api.follow.FollowService;
import dev.instaclone.api.profile.ProfileDtos.ProfileResponse;
import dev.instaclone.api.profile.ProfileDtos.UpdateProfileRequest;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.api.web.ProblemSchema;
import dev.instaclone.common.account.FieldError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
public class ProfileController {

    private final ProfileService profiles;
    private final FollowService follows;

    public ProfileController(ProfileService profiles, FollowService follows) {
        this.profiles = profiles;
        this.follows = follows;
    }

    @GetMapping("/users/{username}")
    @Operation(summary = "A user's public profile; the username is case-insensitive")
    @ApiResponse(responseCode = "200", description = "The profile")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No user has this username", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public ProfileResponse profile(@AuthenticationPrincipal Jwt jwt, @PathVariable String username) {
        User user = profiles.byUsername(username);
        return profiles.toResponse(user, follows.follows(CurrentUser.id(jwt), user.getId()));
    }

    /**
     * Edits only the caller's own profile: there is no user id in the path, so there is nothing to
     * check ownership of. The body is read as a tree so an omitted field can be told apart from an
     * empty one.
     */
    @PatchMapping(path = "/me/profile", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Edit your display name and bio; omitted fields stay unchanged, empty strings clear them")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(
            content = @Content(schema = @Schema(implementation = UpdateProfileRequest.class)))
    @ApiResponse(responseCode = "200", description = "The updated profile")
    @ApiResponse(responseCode = "400", description = "Invalid fields", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public ProfileResponse updateMyProfile(@AuthenticationPrincipal Jwt jwt, @RequestBody JsonNode body) {
        if (!body.isObject()) {
            throw ApiProblem.validation(List.of(new FieldError("body", "Expected a JSON object")));
        }
        return profiles.toResponse(profiles.update(CurrentUser.id(jwt), field(body, "displayName"), field(body, "bio")), false);
    }

    private static ProfileService.Change field(JsonNode body, String name) {
        if (!body.has(name)) {
            return null;
        }
        JsonNode value = body.get(name);
        if (value.isNull()) {
            return new ProfileService.Change(null);
        }
        if (!value.isString()) {
            throw ApiProblem.validation(List.of(new FieldError(name, "Must be a string")));
        }
        return new ProfileService.Change(value.asString());
    }
}
