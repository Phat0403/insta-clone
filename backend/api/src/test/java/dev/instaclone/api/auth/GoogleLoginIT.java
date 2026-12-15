package dev.instaclone.api.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import dev.instaclone.common.id.IdGenerator;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/** Google sign-in end to end, with ID tokens signed by a local key published as Google's key set. */
@TestPropertySource(properties = "app.auth.google.client-id=" + FakeGoogle.CLIENT_ID)
class GoogleLoginIT extends ApiIntegrationTest {

    private static final FakeGoogle GOOGLE = new FakeGoogle();

    @DynamicPropertySource
    static void google(DynamicPropertyRegistry registry) {
        registry.add("app.auth.google.jwk-set-uri", GOOGLE::jwkSetUri);
    }

    @AfterAll
    static void stopGoogle() {
        GOOGLE.close();
    }

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    IdGenerator ids;

    @Test
    void firstSignInCreatesAPasswordlessAccountFromTheGoogleProfile() {
        String local = uniqueUsername();
        String subject = newSubject();

        HttpResponse<String> response = google(GOOGLE.token(subject,
                local.toUpperCase(Locale.ROOT) + ".Pics+insta@Example.com", "  Ana Dev "));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode body = json(response);
        assertThat(body.get("user").get("username").asString()).isEqualTo(local + ".pics");
        assertThat(body.get("expiresIn").asLong()).isEqualTo(900);
        assertThat(body.has("refreshToken")).isFalse();
        assertThat(refreshSetCookie(response)).contains("HttpOnly").contains("Path=/api/v1/auth");
        String userId = body.get("user").get("id").asString();
        JsonNode me = json(getAuthenticated("/api/v1/me", body.get("accessToken").asString()));
        assertThat(me.get("id").asString()).isEqualTo(userId);
        assertThat(me.get("email").asString()).isEqualTo(local + ".pics+insta@example.com");
        Map<String, Object> row = jdbc.queryForMap("select display_name, password_hash from users where id = ?",
                Long.parseLong(userId));
        assertThat(row.get("display_name")).isEqualTo("Ana Dev");
        assertThat(row.get("password_hash")).isNull();
        assertThat(linkedUserId(subject)).isEqualTo(Long.parseLong(userId));
    }

    @Test
    void repeatSignInFindsTheLinkedAccountEvenAfterTheEmailChanged() {
        String subject = newSubject();
        String firstEmail = uniqueUsername() + "@gmail.com";
        String laterEmail = uniqueUsername() + "@gmail.com";
        String firstId = json(google(GOOGLE.token(subject, firstEmail, "Ana"))).get("user").get("id").asString();

        // Google also issues tokens with the scheme-less issuer.
        HttpResponse<String> again = google(GOOGLE.token(subject, laterEmail, "Ana",
                claims -> claims.issuer("accounts.google.com")));

        assertThat(again.statusCode()).as(again.body()).isEqualTo(200);
        assertThat(json(again).get("user").get("id").asString()).isEqualTo(firstId);
        assertThat(usersWithEmail(laterEmail)).isZero();
    }

    @Test
    void existingPasswordAccountWithTheSameEmailIsLinked() {
        TestAccount account = signup();
        String subject = newSubject();

        HttpResponse<String> response = google(GOOGLE.token(subject, account.email().toUpperCase(Locale.ROOT), "Ana"));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(json(response).get("user").get("id").asString()).isEqualTo(account.id());
        assertThat(linkedUserId(subject)).isEqualTo(Long.parseLong(account.id()));
        assertThat(post("/api/v1/auth/login", Map.of("identifier", account.username(), "password", PASSWORD))
                .statusCode()).isEqualTo(200);
    }

    @Test
    void takenDerivedUsernameGetsTheFirstFreeNumber() {
        TestAccount account = signup();
        insertUserNamed(account.username() + "1");

        HttpResponse<String> response = google(GOOGLE.token(newSubject(), account.username() + "@elsewhere.example", null));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(json(response).get("user").get("username").asString()).isEqualTo(account.username() + "2");
    }

    @Test
    void tokenExpiredWithinTheClockSkewIsAccepted() {
        Instant now = Instant.now();
        String token = GOOGLE.token(newSubject(), uniqueUsername() + "@gmail.com", "Ana", claims -> claims
                .issueTime(Date.from(now.minus(Duration.ofHours(1))))
                .expirationTime(Date.from(now.minusSeconds(20))));

        assertThat(google(token).statusCode()).isEqualTo(200);
    }

    @Test
    void mobileClientGetsTheRefreshTokenInTheBody() {
        HttpResponse<String> response = google(GOOGLE.token(newSubject(), uniqueUsername() + "@gmail.com", "Ana"),
                "X-Client-Platform", "mobile");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(json(response).get("refreshToken").asString()).isNotBlank();
        assertThat(refreshSetCookie(response)).isNull();
    }

    @Test
    void accountWithoutAPasswordCannotLogInWithOne() {
        String email = uniqueUsername() + "@gmail.com";
        String username = json(google(GOOGLE.token(newSubject(), email, "Ana"))).get("user").get("username").asString();

        // The plaintext of the dummy hash unknown accounts are compared against must not open a passwordless account.
        assertProblem(post("/api/v1/auth/login",
                        Map.of("identifier", username, "password", "timing-equalizer-not-a-real-password")),
                401, "/problems/invalid-credentials");
        assertProblem(post("/api/v1/auth/login", Map.of("identifier", email, "password", PASSWORD)),
                401, "/problems/invalid-credentials");
    }

    static Stream<Arguments> untrustedTokens() {
        Instant now = Instant.now();
        return Stream.of(
                untrusted("another client's token", (subject, email) -> GOOGLE.token(subject, email, "Ana",
                        claims -> claims.audience("someone-else.apps.googleusercontent.com"))),
                untrusted("another issuer", (subject, email) -> GOOGLE.token(subject, email, "Ana",
                        claims -> claims.issuer("https://accounts.evil.example"))),
                untrusted("expired", (subject, email) -> GOOGLE.token(subject, email, "Ana", claims -> claims
                        .issueTime(Date.from(now.minus(Duration.ofHours(2))))
                        .expirationTime(Date.from(now.minus(Duration.ofMinutes(5)))))),
                untrusted("unverified email", (subject, email) -> GOOGLE.token(subject, email, "Ana",
                        claims -> claims.claim("email_verified", false))),
                untrusted("no email", (subject, email) -> GOOGLE.token(subject, email, "Ana",
                        claims -> claims.claim("email", null))),
                untrusted("forged signature", (subject, email) -> GOOGLE.forgedToken(subject, email, "Ana")),
                untrusted("not a token", (subject, email) -> "not-a-jwt"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("untrustedTokens")
    void untrustedTokenIsRejectedAndChangesNothing(String name, BiFunction<String, String, String> token) {
        String subject = newSubject();
        String email = uniqueUsername() + "@gmail.com";

        HttpResponse<String> response = google(token.apply(subject, email));

        assertProblem(response, 401, "/problems/invalid-google-credential");
        assertThat(refreshSetCookie(response)).isNull();
        assertThat(usersWithEmail(email)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from user_identities where subject = ?", Integer.class, subject))
                .isZero();
    }

    private HttpResponse<String> google(String credential, String... headers) {
        return post("/api/v1/auth/google", Map.of("credential", credential), headers);
    }

    private Long linkedUserId(String subject) {
        return jdbc.queryForObject("select user_id from user_identities where provider = 'google' and subject = ?",
                Long.class, subject);
    }

    private int usersWithEmail(String email) {
        return jdbc.queryForObject("select count(*) from users where email = ?", Integer.class, email);
    }

    private void insertUserNamed(String username) {
        jdbc.update("insert into users (id, username, email, password_hash, created_at, updated_at) "
                + "values (?, ?, ?, 'x', now(), now())", ids.next(), username, username + "@example.com");
    }

    private static String newSubject() {
        return UUID.randomUUID().toString();
    }

    private static Arguments untrusted(String name, BiFunction<String, String, String> token) {
        return Arguments.of(name, token);
    }
}
