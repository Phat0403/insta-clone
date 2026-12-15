package dev.instaclone.api.auth;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/** Request and response bodies of the auth endpoints. Account ids are strings (64-bit ids exceed JS precision). */
public final class AuthDtos {

    private AuthDtos() {
    }

    @Schema(requiredProperties = {"email", "username", "password"})
    public record SignupRequest(String email, String username, String password) {
    }

    @Schema(requiredProperties = {"identifier", "password"},
            description = "identifier is a username or an email, case-insensitive")
    public record LoginRequest(String identifier, String password) {
    }

    @Schema(requiredProperties = {"credential"},
            description = "credential is the Google ID token from Google Identity Services")
    public record GoogleLoginRequest(String credential) {
    }

    @Schema(description = "Mobile clients only; web clients send the refresh_token cookie instead")
    public record RefreshRequest(String refreshToken) {
    }

    @Schema(name = "AccountSummary", requiredProperties = {"id", "username"})
    public record AccountSummary(String id, String username) {

        static AccountSummary of(User user) {
            return new AccountSummary(Long.toString(user.getId()), user.getUsername());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(requiredProperties = {"accessToken", "expiresIn", "user"})
    public record AuthResponse(
            String accessToken,
            @Schema(description = "Access token lifetime in seconds") long expiresIn,
            @Schema(description = "Only for mobile clients (X-Client-Platform: mobile)") String refreshToken,
            AccountSummary user) {
    }

    @Schema(name = "Me", requiredProperties = {"id", "username", "email", "avatarUrl"})
    public record MeResponse(String id, String username, String email, @Schema(nullable = true) String avatarUrl) {
    }
}
