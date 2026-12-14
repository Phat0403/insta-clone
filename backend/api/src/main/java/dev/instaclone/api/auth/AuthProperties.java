package dev.instaclone.api.auth;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Token settings. {@code jwtSecret} comes from the {@code AUTH_JWT_SECRET} environment variable in
 * deployed environments; startup fails without one of at least 32 bytes (HS256 key size).
 */
@ConfigurationProperties("app.auth")
public record AuthProperties(
        String jwtSecret,
        String issuer,
        Duration accessTokenTtl,
        Duration refreshTokenTtl,
        Argon2 argon2) {

    public AuthProperties {
        if (jwtSecret == null || jwtSecret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException(
                    "app.auth.jwt-secret (AUTH_JWT_SECRET) must be set to at least 32 bytes");
        }
    }

    /** Argon2id cost; defaults are the OWASP minimum (19 MiB, 2 iterations, 1 lane). */
    public record Argon2(int memoryKib, int iterations, int parallelism) {
    }
}
