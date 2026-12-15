package dev.instaclone.api.auth;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * "Continue with Google". {@code clientId} is the OAuth Web client ID from the Google Auth
 * Platform ({@code AUTH_GOOGLE_CLIENT_ID}); blank turns Google sign-in off. The key set URI and
 * issuers are Google's; tests point them at a local key set.
 */
@ConfigurationProperties("app.auth.google")
public record GoogleLoginProperties(
        String clientId,
        String jwkSetUri,
        List<String> issuers,
        Duration clockSkew) {

    public boolean enabled() {
        return clientId != null && !clientId.isBlank();
    }
}
