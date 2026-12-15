package dev.instaclone.api.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.test.ContainerImages;
import dev.instaclone.common.test.DockerControl;
import dev.instaclone.common.test.Http;
import dev.instaclone.common.test.SharedPostgres;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HexFormat;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Real auth limits from application.yaml. Each test uses its own client IP (X-Forwarded-For is
 * trusted from localhost) and its own Valkey, which one test pauses.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.server.port=0",
        "spring.data.redis.timeout=1s",
        "app.rate-limit.rules.test-rule.limit=3",
        "app.rate-limit.rules.test-rule.window=60s"})
@ImportTestcontainers(SharedPostgres.class)
@Testcontainers
class RateLimitIT {

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> VALKEY = new GenericContainer<>(ContainerImages.VALKEY).withExposedPorts(6379);

    private static final String PASSWORD = "correct horse battery";

    @LocalServerPort
    int port;

    @Autowired
    RateLimiter rateLimiter;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MeterRegistry meters;

    @AfterEach
    void unpauseValkey() {
        if (VALKEY.getDockerClient().inspectContainerCmd(VALKEY.getContainerId()).exec().getState().getPaused()) {
            DockerControl.unpause(VALKEY);
        }
    }

    @Test
    void windowAllowsUpToTheLimitPerKey() {
        String key = unique();
        for (int i = 0; i < 3; i++) {
            assertThat(rateLimiter.consume("test-rule", key).allowed()).isTrue();
        }

        RateLimiter.Decision blocked = rateLimiter.consume("test-rule", key);

        assertThat(blocked.allowed()).isFalse();
        assertThat(blocked.retryAfter()).isPositive();
        assertThat(rateLimiter.consume("test-rule", unique()).allowed()).as("other keys unaffected").isTrue();
    }

    @Test
    void eleventhLoginFromOneAddressWithinAMinuteIsThrottled() {
        String ip = randomIp();
        for (int i = 0; i < 10; i++) {
            assertThat(login(ip, unique(), "wrong password").statusCode()).isEqualTo(401);
        }

        HttpResponse<String> response = login(ip, unique(), "wrong password");

        assertThat(response.statusCode()).isEqualTo(429);
        assertThat(response.body()).contains("/problems/rate-limited");
        assertThat(response.headers().firstValue("Retry-After")).hasValueSatisfying(
                seconds -> assertThat(Integer.parseInt(seconds)).isBetween(1, 60));
    }

    @Test
    void googleSignInSharesTheLoginLimitPerAddress() {
        String ip = randomIp();
        for (int i = 0; i < 10; i++) {
            assertThat(login(ip, unique(), "wrong password").statusCode()).isEqualTo(401);
        }

        HttpResponse<String> response = post("/api/v1/auth/google", ip, "{\"credential\":\"not-a-jwt\"}");

        // Throttled before the token is looked at (or Google sign-in being off, as here, is reported).
        assertThat(response.statusCode()).isEqualTo(429);
        assertThat(response.headers().firstValue("Retry-After")).isPresent();
    }

    @Test
    void sixthLoginAfterFiveFailuresIsThrottledEvenWithTheRightPassword() {
        String username = unique();
        assertThat(signup(randomIp(), username).statusCode()).isEqualTo(201);
        for (int i = 0; i < 5; i++) {
            assertThat(login(randomIp(), username, "wrong password").statusCode()).isEqualTo(401);
        }

        HttpResponse<String> response = login(randomIp(), username, PASSWORD);

        assertThat(response.statusCode()).isEqualTo(429);
        assertThat(response.headers().firstValue("Retry-After")).isPresent();
    }

    @Test
    void sixthSignupFromOneAddressWithinAnHourIsThrottledAndCreatesNothing() {
        String ip = randomIp();
        for (int i = 0; i < 5; i++) {
            assertThat(signup(ip, unique()).statusCode()).isEqualTo(201);
        }
        String username = unique();

        HttpResponse<String> response = signup(ip, username);

        assertThat(response.statusCode()).isEqualTo(429);
        assertThat(jdbc.queryForObject("select count(*) from users where username = ?", Integer.class, username))
                .isZero();
    }

    @Test
    void failsOpenWhenValkeyIsUnavailable() {
        String username = unique();
        assertThat(signup(randomIp(), username).statusCode()).isEqualTo(201);
        double errorsBefore = meters.counter("auth.rate_limiter.errors").count();
        DockerControl.pause(VALKEY);

        HttpResponse<String> response = login(randomIp(), username, PASSWORD);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(meters.counter("auth.rate_limiter.errors").count()).isGreaterThan(errorsBefore);
    }

    private HttpResponse<String> login(String ip, String identifier, String password) {
        return post("/api/v1/auth/login", ip,
                "{\"identifier\":\"%s\",\"password\":\"%s\"}".formatted(identifier, password));
    }

    private HttpResponse<String> signup(String ip, String username) {
        return post("/api/v1/auth/signup", ip, "{\"username\":\"%s\",\"email\":\"%s@example.com\",\"password\":\"%s\"}"
                .formatted(username, username, PASSWORD));
    }

    private HttpResponse<String> post(String path, String ip, String json) {
        return Http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .header("X-Forwarded-For", ip)
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build());
    }

    private static String unique() {
        return "r" + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong()).substring(0, 12);
    }

    private static String randomIp() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        return "203.0.%d.%d".formatted(random.nextInt(256), random.nextInt(1, 255));
    }
}
