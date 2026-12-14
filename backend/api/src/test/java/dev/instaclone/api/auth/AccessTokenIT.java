package dev.instaclone.api.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;

class AccessTokenIT extends ApiIntegrationTest {

    @Autowired
    JwtEncoder encoder;

    @Test
    void validTokenIsAccepted() {
        assertThat(getAuthenticated("/api/v1/me", signup().accessToken()).statusCode()).isEqualTo(200);
    }

    @Test
    void missingTokenIsRejectedWithProblem() {
        HttpResponse<String> response = get("/api/v1/me");

        assertProblem(response, 401, "/problems/unauthenticated");
        assertThat(response.headers().firstValue("WWW-Authenticate")).hasValue("Bearer");
    }

    @Test
    void expiredTokenIsRejected() {
        TestAccount account = signup();
        Instant issued = Instant.now().minus(20, ChronoUnit.MINUTES);
        String expired = token(account.id(), "insta-clone", issued, issued.plus(15, ChronoUnit.MINUTES));

        assertProblem(getAuthenticated("/api/v1/me", expired), 401, "/problems/unauthenticated");
    }

    @Test
    void tamperedTokenIsRejected() {
        String token = signup().accessToken();
        char last = token.charAt(token.length() - 1);
        String tampered = token.substring(0, token.length() - 1) + (last == 'A' ? 'B' : 'A');

        assertProblem(getAuthenticated("/api/v1/me", tampered), 401, "/problems/unauthenticated");
    }

    @Test
    void tokenFromAnotherIssuerIsRejected() {
        TestAccount account = signup();
        Instant now = Instant.now();

        String foreign = token(account.id(), "someone-else", now, now.plus(15, ChronoUnit.MINUTES));

        assertProblem(getAuthenticated("/api/v1/me", foreign), 401, "/problems/unauthenticated");
    }

    private String token(String subject, String issuer, Instant issuedAt, Instant expiresAt) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject(subject)
                .issuer(issuer)
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }
}
