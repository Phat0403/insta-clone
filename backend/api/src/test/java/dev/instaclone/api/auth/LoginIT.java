package dev.instaclone.api.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

class LoginIT extends ApiIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void logsInWithUsernameCaseInsensitively() {
        TestAccount account = signup();

        HttpResponse<String> response = post("/api/v1/auth/login",
                Map.of("identifier", account.username().toUpperCase(), "password", PASSWORD));

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json(response);
        assertThat(body.get("expiresIn").asLong()).isEqualTo(900);
        assertThat(body.get("user").get("username").asString()).isEqualTo(account.username());
        assertThat(refreshCookie(response)).isNotBlank().isNotEqualTo(account.refreshToken());
    }

    @Test
    void logsInWithEmail() {
        TestAccount account = signup();

        HttpResponse<String> response = post("/api/v1/auth/login",
                Map.of("identifier", account.email(), "password", PASSWORD));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).get("accessToken").asString()).isNotBlank();
    }

    @Test
    void wrongPasswordAndUnknownUserGetTheSameProblem() {
        TestAccount account = signup();

        HttpResponse<String> wrongPassword = post("/api/v1/auth/login",
                Map.of("identifier", account.username(), "password", "not the password"));
        HttpResponse<String> unknownUser = post("/api/v1/auth/login",
                Map.of("identifier", uniqueUsername(), "password", "not the password"));

        assertProblem(wrongPassword, 401, "/problems/invalid-credentials");
        assertProblem(unknownUser, 401, "/problems/invalid-credentials");
        assertThat(json(wrongPassword).get("detail")).isEqualTo(json(unknownUser).get("detail"));
        assertThat(refreshSetCookie(wrongPassword)).isNull();
    }

    @Test
    void meReturnsTheAuthenticatedAccount() {
        TestAccount account = signup();

        HttpResponse<String> response = getAuthenticated("/api/v1/me", account.accessToken());

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json(response);
        assertThat(body.get("id").isString()).isTrue();
        assertThat(body.get("id").asString()).isEqualTo(account.id());
        assertThat(body.get("username").asString()).isEqualTo(account.username());
        assertThat(body.get("email").asString()).isEqualTo(account.email());
    }

    @Test
    void responsesNeverContainPasswordOrHash() {
        TestAccount account = signup();
        String hash = jdbc.queryForObject("select password_hash from users where id = ?", String.class,
                Long.parseLong(account.id()));

        String bodies = String.join("\n",
                post("/api/v1/auth/login", Map.of("identifier", account.username(), "password", PASSWORD)).body(),
                getAuthenticated("/api/v1/me", account.accessToken()).body(),
                post("/api/v1/auth/login", Map.of("identifier", account.username(), "password", "wrong pass")).body());

        assertThat(bodies).doesNotContain(PASSWORD).doesNotContain(hash).doesNotContain("argon2");
    }
}
