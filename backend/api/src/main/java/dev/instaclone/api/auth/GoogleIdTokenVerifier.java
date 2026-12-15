package dev.instaclone.api.auth;

import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.common.account.CredentialRules;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

/**
 * Verifies Google ID tokens (the {@code credential} Google Identity Services hands the web app):
 * RS256 signature against Google's published keys, issuer, audience = our client ID, expiry and a
 * verified email. Deliberately not a {@code JwtDecoder} bean: the resource server must keep using
 * only the decoder for our own access tokens.
 */
@Component
public class GoogleIdTokenVerifier {

    private static final Duration KEY_SET_TIMEOUT = Duration.ofSeconds(5);

    /** Null when Google sign-in is not configured. */
    private final NimbusJwtDecoder decoder;

    public GoogleIdTokenVerifier(GoogleLoginProperties properties, Clock clock) {
        this.decoder = properties.enabled() ? decoder(properties, clock) : null;
    }

    /**
     * The verified identity, or an {@link ApiProblem}: disabled (404) without a client ID, invalid
     * credential (401) for any token we must not trust, Google unavailable (503) when the key set
     * cannot be fetched.
     */
    public GoogleIdentity verify(String credential) {
        if (decoder == null) {
            throw ApiProblem.googleLoginDisabled();
        }
        if (credential == null || credential.isBlank()) {
            throw ApiProblem.invalidGoogleCredential();
        }
        Jwt jwt;
        try {
            jwt = decoder.decode(credential);
        } catch (BadJwtException e) {
            throw ApiProblem.invalidGoogleCredential();
        } catch (JwtException e) {
            throw ApiProblem.googleUnavailable();
        }
        String email = CredentialRules.normalizeEmail(jwt.getClaimAsString("email"));
        if (jwt.getSubject() == null || jwt.getSubject().isBlank() || CredentialRules.checkEmail(email).isPresent()) {
            throw ApiProblem.invalidGoogleCredential();
        }
        return new GoogleIdentity(jwt.getSubject(), email, jwt.getClaimAsString("name"));
    }

    private static NimbusJwtDecoder decoder(GoogleLoginProperties properties, Clock clock) {
        SimpleClientHttpRequestFactory requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(KEY_SET_TIMEOUT);
        requests.setReadTimeout(KEY_SET_TIMEOUT);
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(properties.jwkSetUri())
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .restOperations(new RestTemplate(requests))
                .build();

        JwtTimestampValidator timestamps = new JwtTimestampValidator(properties.clockSkew());
        timestamps.setClock(clock);
        timestamps.setAllowEmptyExpiryClaim(false);
        Set<String> issuers = Set.copyOf(properties.issuers());
        List<OAuth2TokenValidator<Jwt>> validators = List.of(
                timestamps,
                new JwtClaimValidator<Object>(JwtClaimNames.ISS, iss -> iss != null && issuers.contains(iss.toString())),
                new JwtAudienceValidator(properties.clientId()),
                new JwtClaimValidator<Object>("email_verified",
                        verified -> Boolean.TRUE.equals(verified) || "true".equals(verified)),
                new JwtClaimValidator<Object>("email", email -> email instanceof String value && !value.isBlank()));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(validators));
        return decoder;
    }

    /** A Google account: {@code subject} is its stable id, {@code email} verified and lowercased. */
    public record GoogleIdentity(String subject, String email, String name) {
    }
}
