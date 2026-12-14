package dev.instaclone.api.profile;

import dev.instaclone.api.auth.CurrentUser;
import dev.instaclone.api.media.MediaController;
import dev.instaclone.api.profile.ProfileDtos.ProfileResponse;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.api.web.ProblemSchema;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/me/avatar", produces = MediaType.APPLICATION_JSON_VALUE)
public class AvatarController {

    private final AvatarService avatars;
    private final ProfileService profiles;

    public AvatarController(AvatarService avatars, ProfileService profiles) {
        this.avatars = avatars;
        this.profiles = profiles;
    }

    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Use one of your uploaded images as your avatar; the previous one is released")
    @ApiResponse(responseCode = "200", description = "The updated profile")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No such media item of yours", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "409", description = "Media not uploaded yet, already in use, or uploaded for a post", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public ProfileResponse setAvatar(@AuthenticationPrincipal Jwt jwt, @RequestBody SetAvatarRequest body) {
        long userId = CurrentUser.id(jwt);
        avatars.set(userId, MediaController.parseId(body.mediaId()));
        return profiles.ownProfile(userId);
    }

    @DeleteMapping
    @Operation(summary = "Remove your avatar")
    @ApiResponse(responseCode = "204", description = "Avatar removed (also when there was none)")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public ResponseEntity<Void> removeAvatar(@AuthenticationPrincipal Jwt jwt) {
        avatars.remove(CurrentUser.id(jwt));
        return ResponseEntity.noContent().build();
    }

    @Schema(name = "SetAvatarRequest", requiredProperties = "mediaId")
    public record SetAvatarRequest(String mediaId) {
    }

}
