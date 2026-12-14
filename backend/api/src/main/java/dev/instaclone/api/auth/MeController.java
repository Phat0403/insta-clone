package dev.instaclone.api.auth;

import dev.instaclone.api.auth.AuthDtos.MeResponse;
import dev.instaclone.api.media.MediaProperties;
import dev.instaclone.api.web.ProblemSchema;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
public class MeController {

    private final UserRepository users;
    private final MediaProperties media;

    public MeController(UserRepository users, MediaProperties media) {
        this.users = users;
        this.media = media;
    }

    @GetMapping("/me")
    @Operation(summary = "The authenticated account")
    @ApiResponse(responseCode = "200", description = "The account")
    @ApiResponse(responseCode = "401", description = "Missing, expired or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public MeResponse me(@AuthenticationPrincipal Jwt jwt) {
        User user = users.findById(CurrentUser.id(jwt)).orElseThrow(CurrentUser::gone);
        Long avatar = user.getAvatarMediaId();
        return new MeResponse(Long.toString(user.getId()), user.getUsername(), user.getEmail(),
                avatar == null ? null : media.publicUrl(avatar));
    }
}
