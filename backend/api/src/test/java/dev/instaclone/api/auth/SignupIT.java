package dev.instaclone.api.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

class SignupIT extends ApiIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void createsAccountAndStartsSession() {
        String username = uniqueUsername();
        HttpResponse<String> response = post("/api/v1/auth/signup",
                Map.of("username", username, "email", username + "@example.com", "password", PASSWORD));

        assertThat(response.statusCode()).isEqualTo(201);
        JsonNode body = json(response);
        assertThat(body.get("user").get("id").isString()).isTrue();
        assertThat(body.get("user").get("username").asString()).isEqualTo(username);
        assertThat(body.get("accessToken").asString()).isNotBlank();
        assertThat(body.get("expiresIn").asLong()).isEqualTo(900);
        assertThat(refreshCookie(response)).isNotBlank();
        assertThat(body.has("refreshToken")).isFalse();
    }

    @Test
    void storesOnlyAnArgon2idHash() {
        TestAccount account = signup();

        String hash = jdbc.queryForObject("select password_hash from users where username = ?", String.class,
                account.username());

        assertThat(hash).startsWith("$argon2id$").doesNotContain(PASSWORD);
    }

    @Test
    void normalizesUppercaseUsernameAndEmail() {
        String username = uniqueUsername();
        HttpResponse<String> response = post("/api/v1/auth/signup", Map.of(
                "username", username.toUpperCase(),
                "email", username.toUpperCase() + "@Example.COM",
                "password", PASSWORD));

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(json(response).get("user").get("username").asString()).isEqualTo(username);
        assertThat(jdbc.queryForObject("select email from users where username = ?", String.class, username))
                .isEqualTo(username + "@example.com");
    }

    @Test
    void rejectsCaseInsensitiveDuplicateUsername() {
        TestAccount existing = signup();

        HttpResponse<String> response = post("/api/v1/auth/signup", Map.of(
                "username", existing.username().toUpperCase(),
                "email", uniqueUsername() + "@example.com",
                "password", PASSWORD));

        assertProblem(response, 409, "/problems/username-taken");
        assertThat(json(response).get("errors").get(0).get("field").asString()).isEqualTo("username");
    }

    @Test
    void rejectsCaseInsensitiveDuplicateEmail() {
        TestAccount existing = signup();

        HttpResponse<String> response = post("/api/v1/auth/signup", Map.of(
                "username", uniqueUsername(),
                "email", existing.email().toUpperCase(),
                "password", PASSWORD));

        assertProblem(response, 409, "/problems/email-taken");
    }

    @Test
    void reportsEveryInvalidFieldAndCreatesNothing() {
        String email = uniqueUsername() + "@example.com";

        HttpResponse<String> response = post("/api/v1/auth/signup",
                Map.of("username", "ab", "email", email, "password", "abc1234"));

        assertProblem(response, 400, "/problems/validation");
        assertThat(json(response).get("errors").valueStream().map(e -> e.get("field").asString()))
                .containsExactlyInAnyOrder("username", "password");
        assertThat(jdbc.queryForObject("select count(*) from users where email = ?", Integer.class, email)).isZero();
    }

    @Test
    void rejectsReservedUsername() {
        HttpResponse<String> response = post("/api/v1/auth/signup",
                Map.of("username", "settings", "email", uniqueUsername() + "@example.com", "password", PASSWORD));

        assertProblem(response, 400, "/problems/validation");
        assertThat(json(response).get("errors").get(0).get("message").asString()).contains("not available");
    }

    @Test
    void rejectsMalformedEmailAndCommonPassword() {
        HttpResponse<String> response = post("/api/v1/auth/signup",
                Map.of("username", uniqueUsername(), "email", "ana.example.com", "password", "password123"));

        assertProblem(response, 400, "/problems/validation");
        assertThat(response.body()).contains("\"email\"").contains("too common");
    }

    @Test
    void rejectsMissingBodyAsProblem() {
        assertProblem(post("/api/v1/auth/signup", null), 400, null);
    }
}
