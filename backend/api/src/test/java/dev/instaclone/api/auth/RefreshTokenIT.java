package dev.instaclone.api.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

@ExtendWith(OutputCaptureExtension.class)
class RefreshTokenIT extends ApiIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void webLoginSetsARestrictedCookieAndNoTokenInBody() {
        TestAccount account = signup();

        HttpResponse<String> response = post("/api/v1/auth/login",
                Map.of("identifier", account.username(), "password", PASSWORD));

        assertThat(refreshSetCookie(response))
                .contains("HttpOnly")
                .contains("Secure")
                .contains("SameSite=Strict")
                .contains("Path=/api/v1/auth")
                .contains("Max-Age=2592000")
                .doesNotContain("Domain=");
        assertThat(json(response).has("refreshToken")).isFalse();
    }

    @Test
    void mobileLoginReturnsTokenInBodyWithoutCookie() {
        TestAccount account = signup();

        HttpResponse<String> response = post("/api/v1/auth/login",
                Map.of("identifier", account.username(), "password", PASSWORD), "X-Client-Platform", "mobile");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).get("refreshToken").asString()).hasSize(43);
        assertThat(refreshSetCookie(response)).isNull();
    }

    @Test
    void refreshRotatesTheToken() {
        TestAccount account = signup();

        HttpResponse<String> response = webRefresh(account.refreshToken());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).get("accessToken").asString()).isNotBlank();
        assertThat(refreshCookie(response)).isNotBlank().isNotEqualTo(account.refreshToken());
    }

    @Test
    void replayingARotatedTokenRevokesTheWholeFamily(CapturedOutput output) {
        TestAccount account = signup();
        String r1 = account.refreshToken();
        String r2 = refreshCookie(webRefresh(r1));

        assertProblem(webRefresh(r1), 401, "/problems/invalid-refresh-token");
        assertProblem(webRefresh(r2), 401, "/problems/invalid-refresh-token");
        assertThat(output).contains("auth.refresh_reuse").contains("user_id=" + account.id());
    }

    @Test
    void otherSessionsOfTheSameUserSurviveAReuseRevocation() {
        TestAccount account = signup();
        String otherDevice = refreshCookie(post("/api/v1/auth/login",
                Map.of("identifier", account.username(), "password", PASSWORD)));
        String r1 = account.refreshToken();
        webRefresh(r1);
        webRefresh(r1);

        assertThat(webRefresh(otherDevice).statusCode()).isEqualTo(200);
    }

    @Test
    void expiredRefreshTokenIsRejected() {
        TestAccount account = signup();
        jdbc.update("update refresh_tokens set created_at = now() - interval '31 days', "
                + "expires_at = now() - interval '1 day' where user_id = ?", Long.parseLong(account.id()));

        assertProblem(webRefresh(account.refreshToken()), 401, "/problems/invalid-refresh-token");
    }

    @Test
    void unknownOrMissingRefreshTokenIsRejected() {
        assertProblem(webRefresh("never-issued-token"), 401, "/problems/invalid-refresh-token");
        assertProblem(post("/api/v1/auth/refresh", null, "X-Requested-With", "fetch"), 401,
                "/problems/invalid-refresh-token");
    }

    @Test
    void webRefreshRequiresTheRequestedWithHeader() {
        TestAccount account = signup();

        HttpResponse<String> response = post("/api/v1/auth/refresh", null,
                "Cookie", "refresh_token=" + account.refreshToken());

        assertProblem(response, 403, "/problems/missing-header");
        assertThat(webRefresh(account.refreshToken()).statusCode()).as("token not consumed").isEqualTo(200);
    }

    @Test
    void mobileRefreshUsesTheBody() {
        TestAccount account = signup();
        String mobileToken = json(post("/api/v1/auth/login",
                Map.of("identifier", account.username(), "password", PASSWORD), "X-Client-Platform", "mobile"))
                .get("refreshToken").asString();

        HttpResponse<String> response = post("/api/v1/auth/refresh", Map.of("refreshToken", mobileToken),
                "X-Client-Platform", "mobile");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json(response);
        assertThat(body.get("refreshToken").asString()).isNotEqualTo(mobileToken);
        assertThat(refreshSetCookie(response)).isNull();
    }

    @Test
    void logoutEndsTheSessionAndClearsTheCookie() {
        TestAccount account = signup();

        HttpResponse<String> response = post("/api/v1/auth/logout", null,
                "Cookie", "refresh_token=" + account.refreshToken(), "X-Requested-With", "fetch");

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(refreshSetCookie(response)).startsWith("refresh_token=;").contains("Max-Age=0");
        assertProblem(webRefresh(account.refreshToken()), 401, "/problems/invalid-refresh-token");
    }

    @Test
    void logoutWithoutASessionStillSucceeds() {
        assertThat(post("/api/v1/auth/logout", null, "X-Requested-With", "fetch").statusCode()).isEqualTo(204);
        assertThat(post("/api/v1/auth/logout", Map.of(), "X-Client-Platform", "mobile").statusCode()).isEqualTo(204);
    }

    private HttpResponse<String> webRefresh(String refreshToken) {
        return post("/api/v1/auth/refresh", null,
                "Cookie", "refresh_token=" + refreshToken, "X-Requested-With", "fetch");
    }
}
