package dev.instaclone.api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.instaclone.api.web.ApiProblem;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class GoogleIdTokenVerifierTest {

    @Test
    void acceptsAGoogleStyleTokenWithTheStringFormOfEmailVerified() {
        try (FakeGoogle google = new FakeGoogle()) {
            GoogleIdTokenVerifier verifier = verifier(google.jwkSetUri());

            GoogleIdTokenVerifier.GoogleIdentity identity = verifier.verify(google.token("sub-1", "Ana@Example.com",
                    "Ana", claims -> claims.claim("email_verified", "true")));

            assertThat(identity).isEqualTo(new GoogleIdTokenVerifier.GoogleIdentity("sub-1", "ana@example.com", "Ana"));
        }
    }

    @Test
    void unreachableKeySetIsAServiceProblemNotAnInvalidToken() {
        String token;
        String closedUri;
        try (FakeGoogle google = new FakeGoogle()) {
            token = google.token("sub-1", "ana@example.com", "Ana");
            closedUri = google.jwkSetUri();
        }

        ApiProblem problem = catchThrowableOfType(ApiProblem.class, () -> verifier(closedUri).verify(token));

        assertThat(problem.type()).hasToString("/problems/google-unavailable");
        assertThat(problem.status().value()).isEqualTo(503);
    }

    @Test
    void withoutAClientIdEveryTokenIsAnsweredAsDisabled() {
        GoogleIdTokenVerifier verifier = new GoogleIdTokenVerifier(
                new GoogleLoginProperties(" ", "http://127.0.0.1:1/certs", List.of(FakeGoogle.ISSUER), Duration.ofSeconds(60)),
                Clock.systemUTC());

        ApiProblem problem = catchThrowableOfType(ApiProblem.class, () -> verifier.verify("anything"));

        assertThat(problem.type()).hasToString("/problems/google-login-disabled");
    }

    private static GoogleIdTokenVerifier verifier(String jwkSetUri) {
        return new GoogleIdTokenVerifier(new GoogleLoginProperties(FakeGoogle.CLIENT_ID, jwkSetUri,
                List.of(FakeGoogle.ISSUER, "accounts.google.com"), Duration.ofSeconds(60)), Clock.systemUTC());
    }
}
