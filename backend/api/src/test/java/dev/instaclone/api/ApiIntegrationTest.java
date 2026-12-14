package dev.instaclone.api;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.id.IdGenerator;
import dev.instaclone.common.media.PostPublisher;
import dev.instaclone.common.test.Http;
import dev.instaclone.common.test.SharedMinio;
import dev.instaclone.common.test.SharedPostgres;
import dev.instaclone.common.test.SharedValkey;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Base for API integration tests: real HTTP ports, shared Postgres + Valkey containers. Auth rate
 * limits are raised so tests can sign up freely; {@code RateLimitIT} checks the real limits. No
 * worker runs here, so like counts are updated synchronously; {@code LikeBufferIT} covers the
 * buffered path.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.server.port=0",
        "app.likes.buffered=false",
        "app.rate-limit.rules.signup-ip.limit=100000",
        "app.rate-limit.rules.login-ip.limit=100000",
        "app.rate-limit.rules.login-id-fail.limit=100000"})
@ImportTestcontainers({SharedPostgres.class, SharedValkey.class})
public abstract class ApiIntegrationTest {

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry registry) {
        SharedMinio.register(registry);
    }

    protected static final JsonMapper JSON = JsonMapper.builder().build();
    protected static final String PASSWORD = "correct horse battery";

    @Autowired
    private JdbcTemplate testJdbc;

    @Autowired
    private IdGenerator testIds;

    @Autowired
    private PostPublisher testPublisher;

    @Autowired
    private TransactionTemplate testTransactions;

    @LocalServerPort
    protected int port;

    @LocalManagementPort
    protected int managementPort;

    protected String url(String path) {
        return "http://localhost:" + port + path;
    }

    protected String managementUrl(String path) {
        return "http://localhost:" + managementPort + path;
    }

    /** GET with optional header name/value pairs. */
    protected HttpResponse<String> get(String path, String... headers) {
        return Http.send(request(path, headers).GET().build());
    }

    /** POST a JSON body ({@code null} for none) with optional header name/value pairs. */
    protected HttpResponse<String> post(String path, Object body, String... headers) {
        HttpRequest.BodyPublisher publisher = body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body));
        return Http.send(request(path, headers).header("Content-Type", "application/json").POST(publisher).build());
    }

    protected HttpResponse<String> getAuthenticated(String path, String accessToken) {
        return get(path, "Authorization", "Bearer " + accessToken);
    }

    /** Signs up a fresh account with a unique username and email. */
    protected TestAccount signup() {
        String username = uniqueUsername();
        String email = username + "@example.com";
        HttpResponse<String> response = post("/api/v1/auth/signup",
                Map.of("username", username, "email", email, "password", PASSWORD));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        JsonNode body = json(response);
        return new TestAccount(body.get("user").get("id").asString(), username, email,
                body.get("accessToken").asString(), refreshCookie(response));
    }

    /** Uploads a small post image as {@code account} through the real presigned flow; returns the UPLOADED media id. */
    protected long uploadAndConfirm(TestAccount account) {
        return uploadAndConfirm(account, "post");
    }

    /** Like {@link #uploadAndConfirm(TestAccount)} for an avatar (public bucket). */
    protected long uploadAvatarAndConfirm(TestAccount account) {
        return uploadAndConfirm(account, "avatar");
    }

    private long uploadAndConfirm(TestAccount account, String purpose) {
        byte[] image = "test image bytes".getBytes();
        JsonNode ticket = json(post("/api/v1/media/upload-urls",
                Map.of("contentType", "image/jpeg", "sizeBytes", image.length, "purpose", purpose),
                "Authorization", "Bearer " + account.accessToken()));
        HttpResponse<String> put = Http.send(HttpRequest.newBuilder(URI.create(ticket.get("uploadUrl").asString()))
                .header("Content-Type", "image/jpeg")
                .header("Cache-Control", ticket.get("headers").get("Cache-Control").asString())
                .PUT(HttpRequest.BodyPublishers.ofByteArray(image))
                .build());
        assertThat(put.statusCode()).isEqualTo(200);
        String mediaId = ticket.get("mediaId").asString();
        assertThat(post("/api/v1/media/" + mediaId + "/confirm", null, "Authorization", "Bearer " + account.accessToken())
                .statusCode()).isEqualTo(200);
        return Long.parseLong(mediaId);
    }

    /**
     * Publishes a post the way the worker does once its images are processed (no worker runs in
     * api tests): PROCESSING -> PUBLISHED, counted in post_count, post.published enqueued.
     */
    protected void publish(String postId) {
        testTransactions.executeWithoutResult(status -> assertThat(testPublisher.publish(Long.parseLong(postId)))
                .as("post %s was PROCESSING", postId).isTrue());
    }

    /** A user row straight in the database (no password, no tokens): for tests that need many users fast. */
    protected long insertUser() {
        long id = testIds.next();
        String username = uniqueUsername();
        testJdbc.update("insert into users (id, username, email, password_hash, created_at, updated_at) "
                + "values (?, ?, ?, 'x', now(), now())", id, username, username + "@example.com");
        return id;
    }

    protected static String uniqueUsername() {
        return "u" + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong()).substring(0, 12);
    }

    protected static JsonNode json(HttpResponse<String> response) {
        return JSON.readTree(response.body());
    }

    /** The full Set-Cookie header for the refresh cookie, or null. */
    protected static String refreshSetCookie(HttpResponse<String> response) {
        return response.headers().allValues("Set-Cookie").stream()
                .filter(cookie -> cookie.startsWith("refresh_token="))
                .findFirst()
                .orElse(null);
    }

    protected static String refreshCookie(HttpResponse<String> response) {
        String setCookie = refreshSetCookie(response);
        return setCookie == null ? null : setCookie.substring("refresh_token=".length(), setCookie.indexOf(';'));
    }

    protected static void assertProblem(HttpResponse<String> response, int status, String type) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type"))
                .hasValueSatisfying(contentType -> assertThat(contentType).startsWith("application/problem+json"));
        if (type != null) {
            assertThat(json(response).get("type").asString()).isEqualTo(type);
        }
    }

    private HttpRequest.Builder request(String path, String... headers) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url(path))).timeout(Duration.ofSeconds(30));
        for (int i = 0; i < headers.length; i += 2) {
            builder.header(headers[i], headers[i + 1]);
        }
        return builder;
    }

    protected record TestAccount(String id, String username, String email, String accessToken, String refreshToken) {
    }
}
