package dev.instaclone.api.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The default test configuration has no Google client ID, like a deployment that did not set one. */
class GoogleLoginDisabledIT extends ApiIntegrationTest {

    @Test
    void googleSignInIsNotFoundWithoutAClientId() {
        try (FakeGoogle google = new FakeGoogle()) {
            HttpResponse<String> response = post("/api/v1/auth/google",
                    Map.of("credential", google.token("subject-1", uniqueUsername() + "@gmail.com", "Ana")));

            assertProblem(response, 404, "/problems/google-login-disabled");
            assertThat(refreshSetCookie(response)).isNull();
        }
    }
}
