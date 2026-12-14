package dev.instaclone.api.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import dev.instaclone.common.test.Http;

class ApiConventionsIT extends ApiIntegrationTest {

    private static final String WEB_ORIGIN = "http://localhost:5173";

    @Test
    void unknownEndpointReturnsProblemDetails() {
        HttpResponse<String> response = getAuthenticated("/api/v1/does-not-exist", signup().accessToken());

        assertProblem(response, 404, null);
        JsonNode body = json(response);
        assertThat(body.get("status").asInt()).isEqualTo(404);
        assertThat(body.has("title")).isTrue();
    }

    @Test
    void unauthenticatedRequestToAnyOtherPathIsRejected() {
        assertProblem(get("/api/v1/does-not-exist"), 401, "/problems/unauthenticated");
    }

    @Test
    void preflightFromConfiguredWebOriginIsAllowed() {
        HttpResponse<String> response = Http.send(preflight(WEB_ORIGIN, "/api/v1/auth/refresh"));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).hasValue(WEB_ORIGIN);
        assertThat(response.headers().firstValue("Access-Control-Allow-Credentials")).hasValue("true");
    }

    @Test
    void preflightFromForeignOriginIsRejected() {
        HttpResponse<String> response = Http.send(preflight("https://evil.example", "/api/v1/auth/refresh"));

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
    }

    private HttpRequest preflight(String origin, String path) {
        return HttpRequest.newBuilder(URI.create(url(path)))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .header("Origin", origin)
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "x-requested-with")
                .build();
    }
}
